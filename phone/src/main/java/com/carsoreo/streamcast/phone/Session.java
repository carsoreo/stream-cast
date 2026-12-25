package com.carsoreo.streamcast.phone;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.webkit.CookieManager;

import com.carsoreo.streamcast.link.Choice;
import com.carsoreo.streamcast.link.Fallback;
import com.carsoreo.streamcast.link.Fetch;
import com.carsoreo.streamcast.link.Relay;
import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.TvLink;
import com.carsoreo.streamcast.link.Urls;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Predicate;

/** One stream on one TV, from "Play on TV" to the end. Everything but the calls to the TV runs in the main thread. */
final class Session {

    interface Listener {
        /** The state on the TV or here has changed. */
        void changed();

        /** The TV did not get the stream. @param closed its app is not open, and does not open by itself */
        void notSent(boolean closed);

        /** "Stop" did not reach the TV. */
        void notStopped();

        /** Another link is on the TV now. */
        void renewed();

        /** The end; the session does nothing more. @param over false when the TV may still be playing */
        void ended(boolean over);
    }

    private static final int LOST_MS = 180_000;
    private static final int STOP_TRIES = 4;
    /** A TV in standby may only hear the second one. */
    private static final int BRING_TRIES = 2;
    /** The TV has said yes, and shows nothing of it. */
    private static final int NOT_THERE_MS = 30_000;
    /** Or near the start. */
    private static final long NEAR_THE_END_MS = 10_000;
    /** So long the TV waits for a new link, a little less. */
    private static final long TV_WAITS_MS = 50_000;
    private static final long LONGEST_MS = 12 * 3_600_000L;

    private final Context context;
    private final TvLink tv;
    private final String page;
    /** The page that led to that one, or null. */
    private final String from;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService calls = Executors.newSingleThreadExecutor();
    private final Fallback fallback = new Fallback();
    private final PowerManager.WakeLock awake;
    private final WifiManager.WifiLock wifi;

    private Stream stream;
    /** When the page asked for the link. */
    private long linkAt;
    private Relay relay;
    Refresher refresher;
    private int answeredNeed;
    private volatile boolean ended;
    /** The TV has begun with this stream. */
    private boolean started;
    /** The relay's address may be out of date: the TV was away, or this session goes on with one that Android had closed. */
    private boolean checkRelay;
    private boolean stopFailed;
    /** Since when the app on the TV is no longer on the screen, or 0. */
    private long awaySince;

    /** The last answer of the TV, see the README; null before the first. */
    JSONObject state;
    /** The TV does not answer. */
    boolean lost;
    /** The page gave no new link. */
    boolean noLink;
    /** Where the page's own videos were, see {@link PageWatch#places}. */
    List<long[]> places = List.of();
    private boolean placed;
    private final long begun = SystemClock.elapsedRealtime();
    private String reported = "";
    /** Somebody looks at the remote: then the position is asked for every second. */
    volatile boolean watched;

    @SuppressWarnings("deprecation")          // the mode that replaces it only works while the app is on the screen
    Session(Context context, TvLink tv, Stream stream, long linkAt, String page, String from, boolean onTv, Listener listener) {
        this.context = context;
        this.tv = tv;
        this.stream = stream;
        this.linkAt = linkAt;
        this.page = page;
        this.from = from;
        this.listener = listener;
        awake = context.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "streamcast:session");
        wifi = context.getSystemService(WifiManager.class).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "streamcast:relay");
        awake.acquire(LONGEST_MS);
        started = checkRelay = placed = onTv;
        if (!onTv) send(false);
        Thread poll = new Thread(this::poll, "tv-state");
        poll.setDaemon(true);
        poll.start();
    }

    /** Enough to go on later. */
    JSONObject save() throws JSONException {
        return new JSONObject().put("tv", tv.address).put("stream", stream.toJson()).put("linkAt", linkAt).put("page", page).put("from", from);
    }

    String title() {
        return stream.title;
    }

    /** The one with the stream. */
    String page() {
        return page;
    }

    String field(String name) {
        return state == null ? "" : state.optString(name);
    }

    boolean refreshing() {
        return refresher != null;
    }

    /** The stream waits on the TV, but its app was left, or the TV is off. */
    boolean away() {
        return state != null && state.optBoolean("away");
    }

    List<Choice> choices() {
        return state == null || away() || field("state").equals("error") ? List.of() : Choice.parse(state.optJSONArray("choices"));
    }

    // To the TV

    void choose(String kind, String id) {
        later(() -> {
            try {
                tv.choose(kind, id);
            } catch (IOException e) {
                // The state still shows what is on.
            }
        });
    }

    /** "Play on TV" for what waits there: the TV knows where it was. */
    void bring() {
        Stream direct = stream;
        Relay through = relay;
        later(() -> {
            IOException failed = null;
            for (int i = 0; i < BRING_TRIES; i++) {
                try {
                    play(direct, through, false);
                    return;
                } catch (TvLink.Refused e) {
                    failed = e;
                    break;
                } catch (IOException e) {
                    failed = e;
                }
            }
            boolean closed = TvLink.Refused.is(failed, "closed");
            handler.post(() -> {
                if (!ended) listener.notSent(closed);
            });
        });
    }

    private void play(Stream direct, Relay through, boolean again) throws IOException {
        tv.play(through == null ? direct : through.through(direct, withBrowserCookies(direct)), again, through != null);
    }

    void command(String what, long ms) {
        later(() -> {
            try {
                tv.command(what, ms);
            } catch (IOException e) {
                // The next answer, or none, shows it.
            }
        });
    }

    private void later(Runnable call) {
        try {
            calls.execute(call);
        } catch (RejectedExecutionException e) {
            // It is over.
        }
    }

    /** Over only when the TV knows. When it cannot be reached the remote stays for another try; the second time it goes, see {@link Connector#resume}. */
    void stop() {
        later(() -> {
            for (int i = 1; !ended; i++) {
                try {
                    tv.command("stop", 0);
                    break;
                } catch (TvLink.Refused e) {
                    break;
                } catch (IOException e) {
                    if (i == STOP_TRIES) {
                        handler.post(() -> {
                            if (ended) return;
                            listener.notStopped();
                            if (stopFailed) end(false);
                            stopFailed = true;
                        });
                        return;
                    }
                    try {
                        Thread.sleep(1_000);
                    } catch (InterruptedException e2) {
                        return;
                    }
                }
            }
            handler.post(() -> end(true));
        });
    }

    private void send(boolean again) {
        send(again, System.nanoTime());
    }

    private void send(boolean again, long since) {
        if (ended) return;
        Stream direct = stream;
        Relay through = relay;
        later(() -> {
            try {
                play(direct, through, again);
            } catch (TvLink.Refused e) {
                handler.post(again ? () -> end(true) : () -> notSent(true, e.why.equals("closed")));          // stopped on the TV meanwhile, or no longer paired
            } catch (IOException e) {
                boolean waits = System.nanoTime() - since < TV_WAITS_MS * 1_000_000L;
                handler.post(() -> {
                    if (!again) notSent(false, false);
                    else if (waits && direct == stream && through == relay) handler.postDelayed(() -> send(true, since), 2_000);
                });
            }
        });
    }

    /** @param sure false when it may have arrived after all, and what was on before may still be */
    private void notSent(boolean sure, boolean closed) {
        if (!ended) listener.notSent(closed);
        end(sure);
    }

    /** The browser has the newest cookies. Only for the sites of the stream: its playlist can name any other, and that one gets back what it sets itself. */
    private Fetch.Headers withBrowserCookies(Stream stream) {
        CookieManager cookies = CookieManager.getInstance();
        Predicate<String> ours = url -> {
            String host = Urls.host(url);
            if (Urls.sameSite(host, Urls.host(stream.url)) || page != null && Urls.sameSite(host, Urls.host(page))) return true;
            for (String known : stream.hosts.keySet()) if (Urls.host(known).equals(host)) return true;
            return false;
        };
        Fetch.Headers others = Fetch.with(stream);
        return new Fetch.Headers() {
            @Override
            public Map<String, String> forUrl(String url) {
                if (!ours.test(url)) return others.forUrl(url);
                Map<String, String> headers = stream.headersFor(url);
                String cookie = cookies.getCookie(url);
                if (cookie != null) headers.put("Cookie", cookie);
                return headers;
            }

            @Override
            public void received(String url, Map<String, List<String>> headers) {
                if (!ours.test(url)) {
                    others.received(url, headers);
                    return;
                }
                for (Map.Entry<String, List<String>> header : headers.entrySet()) {
                    if ("Set-Cookie".equalsIgnoreCase(header.getKey())) for (String cookie : header.getValue()) cookies.setCookie(url, cookie);
                }
            }
        };
    }

    // From the TV

    private void poll() {
        long version = 0;
        long lastAnswer = System.nanoTime();
        while (!ended) {
            try {
                JSONObject now = tv.state(version, watched ? 1 : 25);
                lastAnswer = System.nanoTime();
                version = now.optLong("version");
                handler.post(() -> answered(now));
            } catch (TvLink.Refused e) {
                handler.post(() -> end(true));
                return;
            } catch (IOException e) {
                boolean tooLong = System.nanoTime() - lastAnswer > LOST_MS * 1_000_000L;
                version = 0;          // the app on the TV may have started anew and count from one
                handler.post(() -> {
                    lost = checkRelay = true;
                    if (tooLong) end(false);
                    else if (!ended) listener.changed();
                });
                try {
                    Thread.sleep(2_000);
                } catch (InterruptedException e2) {
                    return;
                }
            }
        }
    }

    private void answered(JSONObject now) {
        if (ended) return;
        lost = false;
        boolean ours = stream.id.equals(now.optString("id"));
        if (!ours) {
            // Before the first play has arrived, the TV is still idle or busy with something else.
            if (started) end(true);
            else if (SystemClock.elapsedRealtime() - begun > NOT_THERE_MS) notSent(false, false);
            return;
        }
        boolean first = !started;
        started = true;
        state = now;
        if (first) listener.renewed();
        report();
        if (!away()) awaySince = 0;
        else if (awaySince == 0) awaySince = SystemClock.elapsedRealtime();
        else if (!watched && SystemClock.elapsedRealtime() - awaySince > LOST_MS) {
            end(false);          // the phone need not stay awake for it: the app finds it again when it is opened
            return;
        }
        goOn();
        if (checkRelay) {
            checkRelay = false;
            if (now.optBoolean("relayed") && !now.optString("state").equals("error")) moveRelay();
        }
        JSONObject need = now.optJSONObject("need");
        if (need != null && need.optInt("number") != answeredNeed) {
            answeredNeed = need.optInt("number");
            Report.say("TV was refused: " + need.optInt("status") + " after " + need.optLong("playedMs") / 1_000 + " s");
            Report.keep();
            help(need.optLong("playedMs"));
        }
        listener.changed();
    }

    /** A film goes on where it was on the phone. How long it is tells which of the page's videos it is: another may be advertising. */
    private void goOn() {
        long of = state.optLong("durationMs", -1);
        if (placed || of <= 0 && !state.optBoolean("live") || !Set.of("playing", "paused").contains(field("state"))) return;
        placed = true;
        long at = state.optBoolean("live") ? 0 : place(places, of);
        if (at > 0) command("seek", at);
    }

    static long place(List<long[]> places, long of) {
        for (long[] one : places) {
            if (Math.abs(one[1] - of) <= Math.max(2_000, of / 100) && one[0] >= NEAR_THE_END_MS && one[0] <= of - NEAR_THE_END_MS) return one[0];
        }
        return 0;
    }

    private void report() {
        String now = field("state") + (state.optBoolean("live") ? ", live" : "") + (state.optBoolean("relayed") ? ", through the phone" : "") + (away() ? ", closed" : "") + " " + field("error");
        if (now.equals(reported)) return;
        reported = now;
        Report.say("TV: " + now.trim());
    }

    private void openRelay(InetAddress own) throws IOException {
        Relay opened = new Relay(own);
        handler.post(() -> {
            if (ended) {
                opened.close();
                return;
            }
            if (relay != null) relay.close();
            relay = opened;
            if (!wifi.isHeld()) wifi.acquire();
            send(true);
        });
    }

    /** In another Wi-Fi, or after a new start of the app, the TV looks for the phone where it no longer is. */
    private void moveRelay() {
        Relay before = relay;
        later(() -> {
            try {
                InetAddress own = tv.ownAddress();
                if (before == null || !own.equals(before.address)) openRelay(own);
            } catch (IOException e) {
                // The TV will say so when it gets nothing.
            }
        });
    }

    /** The TV was refused. */
    private void help(long playedMs) {
        switch (fallback.next(playedMs, relay != null, System.currentTimeMillis() - linkAt)) {
            case RELAY:
                later(() -> {
                    try {
                        openRelay(tv.ownAddress());
                    } catch (IOException e) {
                        command("nolink", 0);
                    }
                });
                break;
            case FRESH:
                if (refresher != null) refresher.cancel();
                noLink = false;
                refresher = new Refresher(context, page, from, stream, fresh -> {
                    refresher = null;
                    if (ended) return;
                    Report.say(fresh == null ? "no new link" : "new link " + Report.stream(fresh.url));
                    if (fresh == null) {
                        noLink = true;
                        command("nolink", 0);
                    } else {
                        stream = fresh;
                        linkAt = System.currentTimeMillis();
                        send(true);
                        listener.renewed();
                    }
                    listener.changed();
                });
                break;
            default:
                command("nolink", 0);
        }
    }

    void end(boolean over) {
        if (ended) return;
        ended = true;
        if (refresher != null) refresher.cancel();
        if (relay != null) relay.close();
        if (wifi.isHeld()) wifi.release();
        if (awake.isHeld()) awake.release();
        calls.shutdown();          // what waits, such as "stop", is still sent
        listener.ended(over);
    }
}
