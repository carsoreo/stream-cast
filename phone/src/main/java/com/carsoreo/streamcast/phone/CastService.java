package com.carsoreo.streamcast.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.widget.Toast;

import com.carsoreo.streamcast.link.OnNow;
import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.TvLink;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Keeps the session going while the phone's screen is off, with a small remote in the notification. */
public final class CastService extends Service implements Session.Listener {

    private static final int NOTIFICATION = 1;
    private static final String CHANNEL = "tv";
    /** Many pages may have the same thing, but nobody waits longer. */
    private static final long LOOKS_MS = 10 * 60_000;

    private static final class Order {
        TvLink tv;
        Stream stream;
        long linkAt;
        String page;
        String from;
        List<long[]> places;
        boolean onTv;
    }

    // One process, one main thread: the activity and the service hand things over here.
    private static Order order;
    private static Session session;
    private static final Set<Runnable> watchers = new LinkedHashSet<>();
    private static CastService running;
    /** The other pages with the same thing, or null. */
    private static Tries tries;

    private Store store;
    private String shown;
    /** A page is being looked at, and nothing is on the TV yet. From behind another app Android would not let the service begin when there is. */
    private boolean looks;
    private PowerManager.WakeLock awake;

    /** What is on the TV now, or null. */
    static Session session() {
        return session;
    }

    /** Is told when something changes. */
    static void watch(Runnable changed) {
        watchers.add(changed);
    }

    static void unwatch(Runnable changed) {
        watchers.remove(changed);
        if (session != null && watchers.isEmpty()) session.watched = false;
    }

    private static void tellAll() {
        for (Runnable watcher : new ArrayList<>(watchers)) watcher.run();
    }

    /** What a page is being looked at for while nothing is on the TV yet, or null. */
    static String lookingFor() {
        return session != null || looking().isEmpty() ? null : tries.title();
    }

    /**
     * @param linkAt when the page asked for the link
     * @param from   the page that led to that one, or null
     * @param places where the page's videos were, may still be filled
     */
    static void play(Context context, TvLink tv, Stream stream, long linkAt, String page, String from, List<long[]> places) {
        only(null);
        start(context, tv, stream, linkAt, page, from, places, false);
    }

    /** Something that several pages play: the first whose stream the TV can play. */
    static void play(Context context, TvLink tv, Tries several) {
        Context app = context.getApplicationContext();
        only(several);
        several.begin(new Tries.Tv() {
            @Override
            public void play(Stream stream, long linkAt, OnNow.Way way) {
                Report.say("play " + stream.kind + " " + Report.stream(stream.url) + " from " + Report.place(way.url));
                start(app, tv, stream, linkAt, way.url, way.from, List.of(), false);
            }

            @Override
            public void changed() {
                if (running != null && running.looks && looking().isEmpty()) running.leave();
                else if (running != null && session != null) running.changed();
                else tellAll();
            }

            @Override
            public void nothing() {
                Toast.makeText(app, R.string.no_stream, Toast.LENGTH_SHORT).show();
            }
        });
        if (session != null || looking().isEmpty()) return;
        if (running != null && running.looks) {
            running.show();
            return;
        }
        try {
            app.startForegroundService(new Intent(app, CastService.class));
        } catch (IllegalStateException e) {
            only(null);          // the app is no longer on the screen, and from there nothing could be played
        }
    }

    /** Nor does another page get its turn. */
    static void stop() {
        only(null);
        if (session != null) session.stop();
        else if (running != null && running.looks) running.leave();
    }

    private static void only(Tries now) {
        Tries before = tries;
        tries = now;
        if (before != null) before.cancel();
    }

    /** See {@link Tries#looking}. */
    static Set<String> looking() {
        return tries == null ? Set.of() : tries.looking();
    }

    /** Goes on with what {@link Session#save} kept and the TV still plays. */
    static void resume(Context context, TvLink tv, JSONObject saved) throws JSONException {
        start(context, tv, Stream.parse(saved.getJSONObject("stream")), saved.getLong("linkAt"), saved.optString("page", null), saved.optString("from", null), List.of(), true);
    }

    /** Before the permission was given, Android dropped the notification. */
    static void notifyAgain() {
        if (running == null) return;
        running.shown = null;
        running.changed();
    }

    private static void start(Context context, TvLink tv, Stream stream, long linkAt, String page, String from, List<long[]> places, boolean onTv) {
        order = new Order();
        order.onTv = onTv;
        order.tv = tv;
        order.stream = stream;
        order.linkAt = linkAt;
        order.page = page;
        order.from = from;
        order.places = places;
        if (running != null && (session != null || running.looks)) {
            running.begin();          // with the screen off Android allows no start
            return;
        }
        try {
            context.startForegroundService(new Intent(context, CastService.class));
        } catch (IllegalStateException e) {
            order = null;          // the app is no longer on the screen: Android 12 and newer allow no start from there
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = this;
        store = new Store(this);
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "streamcast:look");
        NotificationChannel channel = new NotificationChannel(CHANNEL, getString(R.string.channel), NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        else startForeground(NOTIFICATION, notification());
        if (order != null) {
            begin();
        } else if (intent != null && "stop".equals(intent.getAction())) {
            stop();
            if (session == null) stopSelf();
        } else if (session == null) {
            looks(!looking().isEmpty());
            if (!looks) stopSelf();
        } else if (intent != null && intent.getAction() != null) {
            if (intent.getAction().equals("bring")) session.bring();
            else session.command(intent.getAction(), 0);
        }
        return START_NOT_STICKY;
    }

    private void begin() {
        Order next = order;
        order = null;
        Session before = session;
        session = null;
        if (before != null) before.end(true);
        session = new Session(this, next.tv, next.stream, next.linkAt, next.page, next.from, next.onTv, this);
        session.places = next.places;
        looks(false);
        changed();
    }

    private void looks(boolean now) {
        looks = now;
        if (now && !awake.isHeld()) awake.acquire(LOOKS_MS);
        else if (!now && awake.isHeld()) awake.release();
    }

    /** No page had a stream, or nobody wants it any more. */
    private void leave() {
        looks(false);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        tellAll();
    }

    @Override
    public void changed() {
        if (tries != null && session != null) tries.said(session.page(), session.away() ? "away" : session.field("state"), session.refreshing() && !session.away());
        String now = session == null ? "" : session.title() + words(this, session) + session.field("state");
        if (!now.equals(shown)) {
            shown = now;
            show();
        }
        tellAll();
    }

    @Override
    public void notSent(boolean closed) {
        Toast.makeText(this, closed ? R.string.tv_closed : R.string.no_tv, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void notStopped() {
        Toast.makeText(this, R.string.no_tv, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void renewed() {
        try {
            if (session != null) store.cast(session.save().toString());
        } catch (JSONException e) {
            store.cast(null);
        }
    }

    @Override
    public void ended(boolean over) {
        Report.say(over ? "over" : "TV lost");
        Report.keep();
        if (session != null) {
            if (over) store.cast(null);
            session = null;
            only(null);
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
        tellAll();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        running = null;
        looks(false);
        if (session != null) session.end(false);
    }

    private void show() {
        getSystemService(NotificationManager.class).notify(NOTIFICATION, notification());
    }

    /** One or two words for what the TV is doing. */
    static String words(Context context, Session session) {
        if (!looking().isEmpty()) return context.getString(R.string.checking);
        if (session.lost) return context.getString(R.string.lost);
        if (session.refreshing()) return context.getString(R.string.new_link);
        if (session.state == null) return context.getString(R.string.connecting);
        if (session.away()) return context.getString(R.string.away);
        String text;
        switch (session.field("state")) {
            case "playing":
                long behind = session.state.optLong("behindMs");
                boolean live = session.state.optBoolean("live");
                text = !live ? context.getString(R.string.playing) : behind < 10_000 ? context.getString(R.string.live) : context.getString(R.string.behind, clock(behind));
                break;
            case "paused":
                text = context.getString(R.string.paused);
                break;
            case "error":
                return session.noLink ? context.getString(R.string.open_page) : session.field("error");
            default:
                text = context.getString(R.string.sent);
        }
        return session.state.optBoolean("relayed") ? text + "  ·  " + context.getString(R.string.by_phone) : text;
    }

    static String clock(long ms) {
        long s = ms / 1_000;
        return s < 3_600 ? String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60) : String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3_600, s / 60 % 60, s % 60);
    }

    private Notification notification() {
        String looking = lookingFor();
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_cast)
                .setColor(getColor(R.color.accent))
                .setContentTitle(session != null ? session.title() : looking != null ? looking : getString(R.string.app_name))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        if (looking != null) builder.setContentText(getString(R.string.checking)).addAction(action("stop", R.string.stop));
        if (session != null) {
            builder.setContentText(words(this, session));
            boolean paused = session.field("state").equals("paused");
            if (session.away()) builder.addAction(action("bring", R.string.play_on_tv));
            else builder.addAction(action(paused ? "resume" : "pause", paused ? R.string.resume : R.string.pause));
            if (!session.away() && session.state != null && session.state.optBoolean("live")) builder.addAction(action("live", R.string.to_live));
            builder.addAction(action("stop", R.string.stop));
        }
        return builder.build();
    }

    private Notification.Action action(String what, int text) {
        Intent intent = new Intent(this, CastService.class).setAction(what);
        PendingIntent pending = PendingIntent.getForegroundService(this, 0, intent, PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder((Icon) null, getString(text), pending).build();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
