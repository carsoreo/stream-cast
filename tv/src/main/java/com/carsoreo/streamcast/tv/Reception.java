package com.carsoreo.streamcast.tv;

import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import androidx.media3.common.C;

import com.carsoreo.streamcast.link.Pairing;
import com.carsoreo.streamcast.link.PrivateAddress;
import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.TvServer;
import com.carsoreo.streamcast.link.TvState;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;

/**
 * Where the phones arrive: the only server of the app, with the pairing, the state and the name on the network. It is there while the
 * app is on the screen or {@link WaitService} runs, so between these two nothing is handed over and nobody is sent away.
 */
final class Reception implements TvServer.Tv {

    /** The app on the screen. Called in the main thread. */
    interface Screen {
        /** The address or a name has changed. */
        void update();

        void play(Stream stream, boolean again, boolean relayed);

        void command(String what, long ms);

        void choose(String kind, String id);

        /** Null takes it away. */
        void showCode(String code);
    }

    /** A stream without a screen: the app was left, or is on its way. */
    static final class Kept {
        Stream stream;
        boolean relayed;
        /** Not set for a live stream. */
        long place;
        boolean paused;
        TrackChoices choices;
        private long since;

        Kept(Stream stream, boolean relayed, long place, boolean paused, TrackChoices choices) {
            this.stream = stream;
            this.relayed = relayed;
            this.place = place;
            this.paused = paused;
            this.choices = choices;
        }
    }

    private static final int NETWORK_MS = 5_000;
    static final long KEEP_MS = 2 * 3_600_000L;
    /** A TV that was asleep takes its time. */
    static final int OPEN_MS = 20_000;

    private static Reception only;

    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ConnectivityManager networks;
    private final PowerManager.WakeLock awake;
    private final Store store;
    final Pairing pairing;
    final TvState state = new TvState();
    private final Runnable look = this::look;
    private final Runnable tooLong = this::drop;
    private final Runnable notOpened = this::notOpened;
    /** After standby the Wi-Fi comes later than the picture. */
    private final ConnectivityManager.NetworkCallback changes = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onLinkPropertiesChanged(Network network, LinkProperties properties) {
            handler.post(look);
        }

        @Override
        public void onLost(Network network) {
            handler.post(look);
        }
    };

    private volatile Screen screen;
    private volatile boolean waiting;
    private TvServer server;
    private Announcer announcer;
    private String address;
    private boolean listening;
    private Kept kept;

    /** In the main thread. */
    static Reception of(Context context) {
        if (only == null) only = new Reception(context.getApplicationContext());
        return only;
    }

    Reception(Context context) {
        this.context = context;
        networks = context.getSystemService(ConnectivityManager.class);
        awake = context.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "streamcast:open");
        awake.setReferenceCounted(false);
        store = new Store(context);
        pairing = new Pairing(store);
        announcer = new Announcer(context);
    }

    /** @return what to go on with, or null */
    Kept enter(Screen now) {
        screen = now;
        handler.removeCallbacks(tooLong);
        handler.removeCallbacks(notOpened);
        if (awake.isHeld()) awake.release();
        if (kept != null && SystemClock.elapsedRealtime() - kept.since >= KEEP_MS) drop();
        Kept on = kept;
        kept = null;
        if (on == null) state.stopped();          // what could not be opened in time is over
        look();
        return on;
    }

    /** @param on what was on, or null */
    void leave(Screen now, Kept on) {
        if (screen != now) return;
        screen = null;
        pairing.cancel();
        keep(on);
        if (on == null) {
            state.stopped();
        } else {
            state.at(on.place == C.TIME_UNSET ? 0 : on.place, 0);          // the player has forgotten it by now
            state.away();
        }
        if (!waiting) close();
    }

    /** The service has begun, or is over. */
    void wait(boolean now) {
        waiting = now;
        if (now) look();
        else if (screen == null) close();
    }

    boolean waits() {
        return waiting;
    }

    /** "192.168.1.50", with the port when it is not the usual one; null without a network. */
    String address() {
        return address == null || server == null ? null : address + (server.port() == TvServer.PORT ? "" : ":" + server.port());
    }

    int port() {
        return server.port();
    }

    private void keep(Kept on) {
        handler.removeCallbacks(tooLong);
        kept = on;
        if (on == null) return;
        on.since = SystemClock.elapsedRealtime();
        handler.postDelayed(tooLong, KEEP_MS);
    }

    private void drop() {
        keep(null);
        state.stopped();
    }

    // The network

    private void close() {
        handler.removeCallbacks(look);
        if (listening) networks.unregisterNetworkCallback(changes);
        listening = false;
        announcer.stop();
        if (server != null) server.close();
        server = null;
        address = null;
    }

    /** Opens the server when there is none, and tells the network where it is. With nobody at the screen, only when the network has changed. */
    private void look() {
        if (screen == null && !waiting) return;
        handler.removeCallbacks(look);
        // The permission may come while the app is on the screen: from adb, or from a page of the settings that only lies over it.
        if (screen != null && !waiting && WaitService.on(context)) WaitService.update(context);
        if (!listening) {
            try {
                networks.registerNetworkCallback(new NetworkRequest.Builder().build(), changes);
                listening = true;
            } catch (RuntimeException e) {
                // Some versions of Android 11 refuse this at times: the next look tries again.
            }
        }
        if (server == null) {
            try {
                server = open(TvServer.PORT);
            } catch (IOException e) {
                try {
                    server = open(0);          // the usual port is taken; the phone hears of the other one by mDNS
                } catch (IOException e2) {
                    // Later, perhaps.
                }
            }
        }
        if (screen != null || server == null || !listening) handler.postDelayed(look, NETWORK_MS);
        String now = ownAddress();
        if (server != null && now != null && !now.equals(address)) {
            announcer.stop();
            announcer = new Announcer(context);
            announcer.start(Store.name(context), server.port());
        }
        address = server == null ? null : now;
        if (screen != null) screen.update();
    }

    private TvServer open(int port) throws IOException {
        return new TvServer(new InetSocketAddress(port), store.id(), Store.name(context), pairing, state, this);
    }

    private static String ownAddress() {
        try {
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!network.isUp() || network.isLoopback()) continue;
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (address instanceof Inet4Address && PrivateAddress.ok(address)) return address.getHostAddress();
                }
            }
        } catch (SocketException e) {
            // No network is one of the answers.
        }
        return null;
    }

    // From the phone, in the server's threads; only with a token but for the code

    @Override
    public boolean onScreen() {
        return screen != null;
    }

    @Override
    public boolean play(Stream stream, boolean again, boolean relayed) {
        // A new link is no wish to see anything: it never opens the app.
        if (screen == null && !again) {
            if (!waiting) return false;
            if (!WaitService.allowed(context)) {
                handler.post(() -> WaitService.update(context));
                return false;
            }
            awake.acquire(OPEN_MS);          // out of standby, the TV would fall asleep again on the way
        }
        handler.post(() -> {
            if (screen != null) screen.play(stream, again, relayed);
            else if (!again) open(stream, relayed);
            else if (kept != null && kept.stream.id.equals(stream.id)) {
                kept.stream = stream;
                kept.relayed = relayed;
                state.relayed(relayed);
            }
        });
        return true;
    }

    /** The only way for the app to come to the screen by itself. */
    private void open(Stream stream, boolean relayed) {
        if (!waiting) return;
        boolean same = kept != null && kept.stream.id.equals(stream.id);
        keep(new Kept(stream, relayed, same ? kept.place : C.TIME_UNSET, false, same ? kept.choices : new TrackChoices()));
        state.opened(stream, relayed);
        handler.removeCallbacks(notOpened);
        handler.postDelayed(notOpened, OPEN_MS);
        // No word when Android does not allow it: then the time runs out.
        context.startActivity(new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void notOpened() {
        keep(null);
        state.failed(context.getString(R.string.error_closed));
    }

    @Override
    public boolean command(String what, long ms) {
        if (screen == null && !what.equals("stop")) return false;
        handler.post(() -> {
            if (screen != null) {
                screen.command(what, ms);
            } else if (what.equals("stop")) {
                handler.removeCallbacks(notOpened);
                if (awake.isHeld()) awake.release();
                drop();
            }
        });
        return true;
    }

    @Override
    public boolean choose(String kind, String id) {
        if (screen == null) return false;
        handler.post(() -> {
            if (screen != null) screen.choose(kind, id);
        });
        return true;
    }

    @Override
    public void showCode(String code) {
        handler.post(() -> {
            if (screen != null) screen.showCode(code);
            else pairing.cancel();          // the app was left just now: a code that nobody sees must not be valid
        });
    }
}
