package com.carsoreo.streamcast.phone;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.webkit.CookieManager;

import com.carsoreo.streamcast.link.Fallback;
import com.carsoreo.streamcast.link.Fetch;
import com.carsoreo.streamcast.link.Relay;
import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.TvLink;

import org.json.JSONObject;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/** One stream on one TV, from "Play on TV" to the end. Everything but the calls to the TV runs in the main thread. */
final class Session {

    interface Listener {
        /** The state on the TV or here has changed. */
        void changed();

        /** The TV never got the stream. */
        void notSent();

        /** The end; the session does nothing more. */
        void ended();
    }

    private static final int LOST_MS = 180_000;
    /** So long the TV waits for a new link, a little less. */
    private static final long TV_WAITS_MS = 50_000;
    private static final long LONGEST_MS = 12 * 3_600_000L;

    private final Context context;
    private final TvLink tv;
    private final String page;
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

    /** The last answer of the TV, see the README; null before the first. */
    JSONObject state;
    /** The TV does not answer. */
    boolean lost;
    /** The page gave no new link. */
    boolean noLink;
    /** Somebody looks at the remote: then the position is asked for every second. */
    volatile boolean watched;

    @SuppressWarnings("deprecation")          // the mode that replaces it only works while the app is on the screen
    Session(Context context, TvLink tv, Stream stream, long linkAt, String page, Listener listener) {
        this.context = context;
        this.tv = tv;
        this.stream = stream;
        this.linkAt = linkAt;
        this.page = page;
        this.listener = listener;
        awake = context.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "streamcast:session");
        wifi = context.getSystemService(WifiManager.class).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "streamcast:relay");
        awake.acquire(LONGEST_MS);
        send(false);
        Thread poll = new Thread(this::poll, "tv-state");
        poll.setDaemon(true);
        poll.start();
    }

    String title() {
        return stream.title;
    }

    String field(String name) {
        return state == null ? "" : state.optString(name);
    }

    boolean refreshing() {
        return refresher != null;
    }

    // To the TV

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

    void stop() {
        command("stop", 0);
        end();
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
                tv.play(through == null ? direct : through.through(direct, withBrowserCookies(direct)), again, through != null);
            } catch (TvLink.Refused e) {
                handler.post(again ? this::end : this::notSent);          // stopped on the TV meanwhile, or no longer paired
            } catch (IOException e) {
                boolean waits = System.nanoTime() - since < TV_WAITS_MS * 1_000_000L;
                handler.post(() -> {
                    if (!again) notSent();
                    else if (waits && direct == stream && through == relay) handler.postDelayed(() -> send(true, since), 2_000);
                });
            }
        });
    }

    private void notSent() {
        if (!ended) listener.notSent();
        end();
    }

    /** On the phone the browser has the cookies for every host. */
    private static Fetch.Headers withBrowserCookies(Stream stream) {
        CookieManager cookies = CookieManager.getInstance();
        return new Fetch.Headers() {
            @Override
            public Map<String, String> forUrl(String url) {
                Map<String, String> headers = stream.headersFor(url);
                String cookie = cookies.getCookie(url);
                if (cookie != null) headers.put("Cookie", cookie);
                return headers;
            }

            @Override
            public void received(String url, Map<String, List<String>> headers) {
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
                handler.post(this::end);
                return;
            } catch (IOException e) {
                boolean tooLong = System.nanoTime() - lastAnswer > LOST_MS * 1_000_000L;
                version = 0;          // the app on the TV may have started anew and count from one
                handler.post(() -> {
                    lost = true;
                    if (tooLong) end();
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
            if (started) end();
            return;
        }
        started = true;
        state = now;
        JSONObject need = now.optJSONObject("need");
        if (need != null && need.optInt("number") != answeredNeed) {
            answeredNeed = need.optInt("number");
            help(need.optLong("playedMs"));
        }
        listener.changed();
    }

    /** The TV was refused. */
    private void help(long playedMs) {
        switch (fallback.next(playedMs, relay != null, System.currentTimeMillis() - linkAt)) {
            case RELAY:
                later(() -> {
                    try {
                        Relay opened = new Relay(tv.ownAddress());
                        handler.post(() -> {
                            if (ended) {
                                opened.close();
                                return;
                            }
                            relay = opened;
                            wifi.acquire();
                            send(true);
                        });
                    } catch (IOException e) {
                        command("nolink", 0);
                    }
                });
                break;
            case FRESH:
                if (refresher != null) refresher.cancel();
                noLink = false;
                refresher = new Refresher(context, page, stream, fresh -> {
                    refresher = null;
                    if (ended) return;
                    if (fresh == null) {
                        noLink = true;
                        command("nolink", 0);
                    } else {
                        stream = fresh;
                        linkAt = System.currentTimeMillis();
                        send(true);
                    }
                    listener.changed();
                });
                break;
            default:
                command("nolink", 0);
        }
    }

    void end() {
        if (ended) return;
        ended = true;
        if (refresher != null) refresher.cancel();
        if (relay != null) relay.close();
        if (wifi.isHeld()) wifi.release();
        if (awake.isHeld()) awake.release();
        calls.shutdown();          // what waits, such as "stop", is still sent
        listener.ended();
    }
}
