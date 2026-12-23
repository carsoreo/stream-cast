package com.carsoreo.streamcast.tv;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.CueGroup;
import androidx.media3.common.util.Log;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.SubtitleView;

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
import java.util.Locale;

/** Waits for the phone and shows what it sends. The TV can be reached for as long as this is on the screen. */
public final class MainActivity extends Activity implements TvServer.Tv, CastPlayer.Screen {

    private static final int OVERLAY_MS = 4_000;
    private static final int ERROR_MS = 12_000;
    private static final int STEP_MS = 10_000;
    private static final int NETWORK_MS = 5_000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TvState state = new TvState();
    private Store store;
    private Pairing pairing;
    private Announcer announcer;
    private TvServer server;
    private CastPlayer cast;
    private String title = "";
    private String address;
    private boolean watching;
    private boolean sure;

    private View frame, idle, overlay, codePanel;
    private TextView message, code, forget, status, toLive;
    private ProgressBar progress;

    private final Runnable hideOverlay = () -> overlay.setVisibility(View.GONE);
    private final Runnable hideCode = () -> showCode(null);
    private final Runnable hideMessage = this::update;
    private final Runnable connect = this::connect;
    private String error;
    private long errorUntil;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Log.setLogLevel(Log.LOG_LEVEL_OFF);          // the player's: its errors can hold addresses
        setContentView(R.layout.activity_main);
        frame = findViewById(R.id.frame);
        idle = findViewById(R.id.idle);
        overlay = findViewById(R.id.overlay);
        codePanel = findViewById(R.id.code_panel);
        message = findViewById(R.id.message);
        code = findViewById(R.id.code);
        forget = findViewById(R.id.forget);
        status = findViewById(R.id.status);
        toLive = findViewById(R.id.to_live);
        progress = findViewById(R.id.progress);
        store = new Store(this);
        pairing = new Pairing(store);
        announcer = new Announcer(this);
        forget.setOnClickListener(v -> forget());
        ((TextView) findViewById(R.id.tv_name)).setText(Store.name(this));
    }

    @Override
    protected void onStart() {
        super.onStart();
        cast = new CastPlayer(this, state, this);
        cast.player.setVideoSurfaceView((SurfaceView) findViewById(R.id.video));
        AspectRatioFrameLayout shape = findViewById(R.id.frame);
        SubtitleView subtitles = findViewById(R.id.subtitles);
        subtitles.setUserDefaultStyle();
        subtitles.setUserDefaultTextSize();
        cast.player.addListener(new Player.Listener() {
            @Override
            public void onVideoSizeChanged(VideoSize size) {
                if (size.height > 0) shape.setAspectRatio(size.width * size.pixelWidthHeightRatio / size.height);
            }

            @Override
            public void onCues(CueGroup cues) {
                subtitles.setCues(cues.cues);
            }
        });
        connect();
        update();
    }

    @Override
    protected void onStop() {
        super.onStop();
        handler.removeCallbacksAndMessages(null);
        announcer.stop();
        if (server != null) server.close();
        server = null;
        address = null;
        pairing.cancel();
        codePanel.setVisibility(View.GONE);
        watching = false;
        cast.release();
    }

    /** Looks at the network every few seconds: after standby the Wi-Fi comes later than the picture. */
    private void connect() {
        handler.postDelayed(connect, NETWORK_MS);
        String now = ownAddress();
        if (server == null) {
            try {
                server = open(TvServer.PORT);
            } catch (IOException e) {
                try {
                    server = open(0);          // the usual port is taken; the phone hears of the other one by mDNS
                } catch (IOException e2) {
                    return;
                }
            }
        }
        if (now != null && !now.equals(address)) {
            announcer.stop();
            announcer = new Announcer(this);
            announcer.start(Store.name(this), server.port());
        }
        address = now;
        ((TextView) findViewById(R.id.tv_address)).setText(now == null ? getString(R.string.no_network)
                : getString(R.string.ready) + "  ·  " + now + (server.port() == TvServer.PORT ? "" : ":" + server.port()));
    }

    private TvServer open(int port) throws IOException {
        return new TvServer(new InetSocketAddress(port), store.id(), Store.name(this), pairing, state, this);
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

    // From the phone, in the server's threads

    @Override
    public void play(Stream stream, boolean again, boolean relayed) {
        runOnUiThread(() -> {
            if (server == null) return;
            state.opened(stream, relayed);
            title = stream.title;
            watching = true;
            error = null;
            cast.play(stream, again);
            if (!again) showOverlay();
        });
    }

    @Override
    public void command(String what, long ms) {
        runOnUiThread(() -> {
            if (server == null) return;
            switch (what) {
                case "pause":
                    cast.pause();
                    break;
                case "resume":
                    cast.resume();
                    break;
                case "stop":
                    leave();
                    return;
                case "live":
                    cast.toLive();
                    break;
                case "seek":
                    cast.seek(ms);
                    break;
                default:
                    cast.noLink();
                    return;
            }
            showOverlay();
        });
    }

    @Override
    public void showCode(String shown) {
        runOnUiThread(() -> {
            handler.removeCallbacks(hideCode);
            if (shown != null && server != null) {
                code.setText(shown);
                handler.postDelayed(hideCode, 120_000);
            }
            codePanel.setVisibility(shown != null && server != null ? View.VISIBLE : View.GONE);
            update();
        });
    }

    // On the screen

    @Override
    public void ended() {
        leave();
    }

    private void leave() {
        watching = false;
        cast.stop();
        update();
    }

    private void forget() {
        if (sure) pairing.forgetAll();
        sure = !sure;
        forget.setText(sure ? R.string.forget_sure : R.string.forget);
        update();
    }

    @Override
    public void failed(int text, Object... values) {
        error = getString(text, values);
        errorUntil = System.currentTimeMillis() + ERROR_MS;
        watching = false;
        state.failed(error);
        handler.removeCallbacks(hideMessage);
        handler.postDelayed(hideMessage, ERROR_MS);
    }

    private void showOverlay() {
        overlay.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideOverlay);
        if (cast.player.getPlayWhenReady()) handler.postDelayed(hideOverlay, OVERLAY_MS);
        update();
    }

    @Override
    public void update() {
        if (server == null && !watching && cast == null) return;
        idle.setVisibility(watching ? View.GONE : View.VISIBLE);
        frame.setVisibility(watching ? View.VISIBLE : View.GONE);
        if (!watching) {
            overlay.setVisibility(View.GONE);
            boolean paired = pairing.paired();
            if (!paired) sure = false;
            forget.setVisibility(paired ? View.VISIBLE : View.GONE);
        }
        Player player = cast.player;
        if (watching && player.isPlaying()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else if (!watching || !player.getPlayWhenReady()) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        String text = null;
        boolean bad = false;
        if (error != null && System.currentTimeMillis() < errorUntil) {
            text = error;
            bad = true;
        } else if (watching && !player.isPlaying() && state.needsLink()) {
            text = getString(R.string.new_link);
        } else if (watching && cast.retrying) {
            text = getString(R.string.again);
        } else if (watching && player.getPlaybackState() == Player.STATE_BUFFERING && overlay.getVisibility() != View.VISIBLE) {
            text = getString(R.string.loading);
        } else if (watching && cast.noSound) {
            text = getString(R.string.no_sound);
        }
        message.setVisibility(text == null ? View.GONE : View.VISIBLE);
        message.setText(text);
        message.setTextColor(getColor(bad ? R.color.error_text : R.color.text));
        if (overlay.getVisibility() == View.VISIBLE) fillOverlay(player);
    }

    private void fillOverlay(Player player) {
        ((TextView) findViewById(R.id.title)).setText(title);
        boolean live = player.isCurrentMediaItemLive();
        long behind = cast.behindMs();
        long duration = player.getDuration();
        boolean timed = !live && duration != C.TIME_UNSET && duration > 0;
        progress.setVisibility(timed ? View.VISIBLE : View.GONE);
        if (timed) progress.setProgress((int) (player.getCurrentPosition() * 1_000 / duration));
        String now;
        if (player.getPlaybackState() != Player.STATE_READY && player.getPlaybackState() != Player.STATE_ENDED) now = getString(R.string.loading);
        else if (live) now = behind < STEP_MS ? getString(R.string.live) : getString(R.string.behind, clock(behind));
        else now = timed ? clock(player.getCurrentPosition()) + " / " + clock(duration) : "";
        if (!player.getPlayWhenReady()) now = getString(R.string.paused) + (now.isEmpty() ? "" : "  ·  " + now);
        status.setText(now);
        toLive.setVisibility(live && (behind >= STEP_MS || !player.getPlayWhenReady()) ? View.VISIBLE : View.GONE);
    }

    static String clock(long ms) {
        long s = ms / 1_000;
        return s < 3_600 ? String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60) : String.format(Locale.ROOT, "%d:%02d:%02d", s / 3_600, s / 60 % 60, s % 60);
    }

    // The TV remote

    @Override
    public boolean onKeyDown(int key, KeyEvent event) {
        if (!watching) return super.onKeyDown(key, event);
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_SPACE:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
                if (event.getRepeatCount() > 0) return true;
                if (cast.player.getPlayWhenReady()) cast.pause();
                else cast.resume();
                break;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                cast.resume();
                break;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                cast.pause();
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                cast.seek(cast.player.getCurrentPosition() - STEP_MS);
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                cast.seek(cast.player.getCurrentPosition() + STEP_MS);
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                cast.toLive();
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
                break;
            case KeyEvent.KEYCODE_MEDIA_STOP:
                leave();
                return true;
            default:
                return super.onKeyDown(key, event);
        }
        showOverlay();
        return true;
    }

    /** First the overlay goes, then the stream, then the app. */
    @Override
    public void onBackPressed() {
        if (watching && overlay.getVisibility() == View.VISIBLE && cast.player.getPlayWhenReady()) overlay.setVisibility(View.GONE);
        else if (watching) leave();
        else super.onBackPressed();
    }
}
