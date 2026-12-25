package com.carsoreo.streamcast.tv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.util.Log;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.SubtitleView;

import com.carsoreo.streamcast.link.Choice;
import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.TvState;

import java.util.List;
import java.util.Locale;

/** Waits for the phone and shows what it sends; the {@link Reception} has the line to it. */
public final class MainActivity extends Activity implements Reception.Screen, CastPlayer.Screen {

    private static final int OVERLAY_MS = 4_000;
    private static final int FADE_MS = 200;
    private static final int ERROR_MS = 12_000;
    private static final int STEP_MS = 10_000;
    /** Under the screensaver the phone would not find the TV, and finding a stream takes a while. Not needed when the app opens by itself. */
    private static final int READY_MS = 30 * 60_000;
    private static final int SURE_MS = 5_000;
    /** Whoever presses OK just when a stream ends does not mean the button that appears. */
    private static final int CALM_MS = 2_000;
    private static final int NO_SOUND_MS = 10_000;
    /** A panel that somebody has forgotten. */
    private static final int CHOOSE_MS = 30_000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Store store;
    private Reception reception;
    private TvState state;
    private CastPlayer cast;
    private String title = "";
    private boolean watching;
    private boolean sure;
    private Stream stream;
    private boolean relayed;
    /** Not behind a launcher that has come, but has not sent it away yet. */
    private boolean front;
    private long readyAt, calmUntil, noSoundAt;

    private View frame, cover, idle, overlay, codePanel, opens, forgetButton;
    private TextView message, code, forget, address, status, toLive, toChoices;
    private ImageView opensNow;
    private ProgressBar progress;
    private SubtitleView subtitles;
    private ChoicePanel choices;

    private final Runnable hideOverlay = () -> {
        overlay.animate().cancel();
        overlay.setVisibility(View.GONE);
        update();
    };
    /** By itself it goes gently; a key takes it away at once. */
    private final Runnable fadeOverlay = () -> overlay.animate().alpha(0).setDuration(FADE_MS).withEndAction(hideOverlay);
    private final Runnable hideCode = () -> showCode(null);
    private final Runnable hideMessage = this::update;
    private final Runnable hideError = () -> {
        error = null;
        update();
    };
    private final Runnable hideChoices = () -> {
        choices.hide();
        if (watching && !cast.player.getPlayWhenReady()) showOverlay();          // a picture that stands still says why
    };
    private final Runnable unsure = () -> sure(false);
    private String error;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Log.setLogLevel(Log.LOG_LEVEL_OFF);          // the player's: its errors can hold addresses
        setContentView(R.layout.activity_main);
        frame = findViewById(R.id.frame);
        cover = findViewById(R.id.cover);
        idle = findViewById(R.id.idle);
        overlay = findViewById(R.id.overlay);
        overlay.addOnLayoutChangeListener((v, l, t, r, b, l0, t0, r0, b0) -> lift());
        codePanel = findViewById(R.id.code_panel);
        message = findViewById(R.id.message);
        code = findViewById(R.id.code);
        forget = findViewById(R.id.forget);
        status = findViewById(R.id.status);
        toLive = findViewById(R.id.to_live);
        toChoices = findViewById(R.id.to_choices);
        opens = findViewById(R.id.opens);
        opensNow = findViewById(R.id.opens_now);
        address = findViewById(R.id.tv_address);
        subtitles = findViewById(R.id.subtitles);
        choices = new ChoicePanel(findViewById(R.id.choices), (kind, id) -> cast.choose(kind, id));
        progress = findViewById(R.id.progress);
        store = new Store(this);
        reception = Reception.of(this);
        state = reception.state;
        forgetButton = findViewById(R.id.forget_button);
        forgetButton.setOnClickListener(v -> forget());
        opens.setOnClickListener(v -> switchOpens());
        ((TextView) findViewById(R.id.tv_name)).setText(Store.name(this));
    }

    @Override
    protected void onStart() {
        super.onStart();
        cast = new CastPlayer(this, state, this);
        cast.player.setVideoSurfaceView((SurfaceView) findViewById(R.id.video));
        AspectRatioFrameLayout shape = findViewById(R.id.frame);
        subtitles.setCues(null);          // those of the time before
        cover.setVisibility(View.VISIBLE);
        subtitles.setUserDefaultStyle();
        subtitles.setUserDefaultTextSize();
        cast.player.addListener(new Player.Listener() {
            @Override
            public void onVideoSizeChanged(VideoSize size) {
                if (size.height > 0) shape.setAspectRatio(size.width * size.pixelWidthHeightRatio / size.height);
            }

            @Override
            public void onRenderedFirstFrame() {
                cover.setVisibility(View.GONE);
            }

            /** Also when another app has taken the sound. */
            @Override
            public void onPlayWhenReadyChanged(boolean play, int reason) {
                if (!watching || play) return;
                ready();          // a break may be long, and under the screensaver the phone could not go on
                showOverlay();
            }
        });
        WaitService.update(this);          // perhaps it was allowed in the settings just now
        ready();
        Reception.Kept kept = reception.enter(this);
        if (kept != null) {
            state.opened(kept.stream, kept.relayed);
            begin(kept.stream, kept.relayed);
            cast.restore(kept.stream, kept.place, kept.paused, kept.choices);
            showOverlay();
        }
        update();
    }

    @Override
    protected void onResume() {
        super.onResume();
        front = true;
    }

    /** {@link #onStop} may come seconds later: too late for one that ends, for the phone may cast again meanwhile. */
    @Override
    protected void onPause() {
        super.onPause();
        front = false;
        if (isFinishing()) left();
    }

    @Override
    protected void onStop() {
        super.onStop();
        left();
    }

    private void left() {
        if (cast == null) return;
        Reception.Kept kept = watching && !isFinishing() ? new Reception.Kept(stream, relayed, cast.place(), true, cast.keepChoices()) : null;
        sure(false);
        error = null;
        handler.removeCallbacksAndMessages(null);
        codePanel.setVisibility(View.GONE);
        choices.hide();
        watching = false;
        cast.release();
        cast = null;
        reception.leave(this, kept);
    }

    // From the phone

    @Override
    public void play(Stream stream, boolean again, boolean relayed) {
        if (again && !state.plays(stream.id)) return;          // meanwhile somebody may have pressed Back
        state.opened(stream, relayed);
        begin(stream, relayed);
        if (!again) {
            choices.hide();
            cover.setVisibility(View.VISIBLE);          // else the last picture of the stream before stays under the new title
            subtitles.setCues(null);
        }
        cast.play(stream, again);
        if (again) return;
        showOverlay();
        if (!front && reception.waits() && WaitService.allowed(this)) startActivity(new Intent(this, MainActivity.class));
    }

    private void begin(Stream stream, boolean relayed) {
        this.stream = stream;
        this.relayed = relayed;
        title = stream.title;
        watching = true;
        error = null;
        noSoundAt = 0;
        sure(false);
    }

    @Override
    public void command(String what, long ms) {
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
        if (watching) showOverlay();
    }

    @Override
    public void choose(String kind, String id) {
        cast.choose(kind, id);
    }

    @Override
    public void showCode(String shown) {
        handler.removeCallbacks(hideCode);
        if (shown != null) {
            code.setText(shown);
            handler.postDelayed(hideCode, 120_000);
        }
        codePanel.setVisibility(shown != null ? View.VISIBLE : View.GONE);
        update();
    }

    // On the screen

    @Override
    public void ended() {
        leave();
    }

    @Override
    public void subtitles(List<Cue> cues) {
        subtitles.setCues(cues);
    }

    private void leave() {
        watching = false;
        error = null;
        choices.hide();
        cast.stop();
        ready();
        calm();
        update();
    }

    private void ready() {
        readyAt = SystemClock.elapsedRealtime();
        handler.removeCallbacks(hideMessage);
        handler.postDelayed(hideMessage, READY_MS);
    }

    private void forget() {
        if (SystemClock.elapsedRealtime() < calmUntil) return;
        if (sure) reception.pairing.forgetAll();
        sure(!sure);
        update();
    }

    /** Without the permission it leads to the settings; {@link #onStart} looks what came of it. */
    private void switchOpens() {
        if (SystemClock.elapsedRealtime() < calmUntil) return;
        boolean on = !WaitService.on(this);
        store.opens(on);
        WaitService.update(this);
        if (on && !WaitService.allowed(this)) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            } catch (ActivityNotFoundException | SecurityException e) {
                error(getString(R.string.error_overlay));
            }
        }
        update();
    }

    private void sure(boolean now) {
        sure = now;
        forget.setText(now ? R.string.forget_sure : R.string.forget);
        forget.setTextColor(now ? getColorStateList(R.color.error_text) : getColorStateList(R.color.focused_text));
        handler.removeCallbacks(unsure);
        if (now) handler.postDelayed(unsure, SURE_MS);
    }

    @Override
    public void failed(int text, Object... values) {
        error(getString(text, values));
        watching = false;
        choices.hide();
        state.failed(error);
        ready();
        calm();
    }

    private void calm() {
        calmUntil = SystemClock.elapsedRealtime() + CALM_MS;
    }

    private void error(String text) {
        error = text;
        handler.removeCallbacks(hideError);
        handler.postDelayed(hideError, ERROR_MS);
    }

    private void showOverlay() {
        if (choices.visible()) return;
        overlay.animate().cancel();
        overlay.setAlpha(1);
        overlay.setVisibility(View.VISIBLE);
        handler.removeCallbacks(fadeOverlay);
        if (cast.player.getPlayWhenReady()) handler.postDelayed(fadeOverlay, OVERLAY_MS);
        update();
    }

    @Override
    public void update() {
        if (cast == null) return;
        boolean asking = codePanel.getVisibility() == View.VISIBLE;
        idle.setVisibility(watching || asking ? View.GONE : View.VISIBLE);
        FrameLayout.LayoutParams place = (FrameLayout.LayoutParams) codePanel.getLayoutParams();
        int gravity = watching ? Gravity.TOP | Gravity.CENTER_HORIZONTAL : Gravity.CENTER;
        if (place.gravity != gravity) {
            place.gravity = gravity;
            codePanel.setLayoutParams(place);
        }
        frame.setVisibility(watching ? View.VISIBLE : View.GONE);
        if (!watching) {
            overlay.setVisibility(View.GONE);
            showAddress(reception.address());
            boolean on = WaitService.on(this);
            opensNow.setImageResource(on ? R.drawable.switch_on : R.drawable.switch_off);
            opens.setContentDescription(getString(R.string.opens) + ", " + getString(on ? R.string.on : R.string.off));
            boolean paired = reception.pairing.paired();
            if (!paired && forgetButton.isFocused()) opens.requestFocus();
            forgetButton.setVisibility(paired ? View.VISIBLE : View.GONE);
        }
        List<Choice> list = cast.choices();
        choices.update(list);
        Player player = cast.player;
        boolean waiting = (watching ? !player.getPlayWhenReady() : asking || !reception.waits()) && SystemClock.elapsedRealtime() - readyAt < READY_MS - 1_000;
        if (watching && player.isPlaying() || waiting) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else if (!watching || !player.getPlayWhenReady()) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        String text = null;
        boolean bad = false;
        if (error != null) {
            text = error;
            bad = true;
        } else if (watching && !player.isPlaying() && state.needsLink()) {
            text = getString(R.string.new_link);
        } else if (watching && cast.retrying) {
            text = getString(R.string.again);
        } else if (watching && player.getPlaybackState() == Player.STATE_BUFFERING && overlay.getVisibility() != View.VISIBLE) {
            text = getString(R.string.loading);
        } else if (watching && cast.noSound) {
            if (noSoundAt == 0) noSoundAt = SystemClock.elapsedRealtime();
            if (SystemClock.elapsedRealtime() - noSoundAt < NO_SOUND_MS) text = getString(R.string.no_sound);
        }
        lift();
        message.setVisibility(text == null ? View.GONE : View.VISIBLE);
        message.setText(text);
        message.setTextColor(getColor(bad ? R.color.error_text : R.color.text));
        if (overlay.getVisibility() == View.VISIBLE) fillOverlay(player);
        toChoices.setVisibility(list.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** Whether a phone can find it has to be seen from across the room. */
    private void showAddress(String at) {
        String now = getString(at == null ? R.string.no_network : R.string.ready);
        SpannableString words = new SpannableString(at == null ? now : now + "  ·  " + at);
        words.setSpan(new ForegroundColorSpan(getColor(at == null ? R.color.error_text : R.color.accent_text)), 0, now.length(), 0);
        address.setText(words);
    }

    /** Neither a message nor the subtitles over the title and the time. */
    private void lift() {
        int up = overlay.getVisibility() == View.VISIBLE ? Math.min(0, overlay.getPaddingTop() - overlay.getHeight()) : 0;
        message.setTranslationY(up);
        // The picture may end above the lower edge of the screen, and its subtitles with it. Half of the shade is too dark for them.
        subtitles.setTranslationY(Math.min(0, up == 0 ? 0 : up - overlay.getPaddingTop() / 2 + ((View) frame.getParent()).getHeight() - frame.getBottom()));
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
        boolean atLive = live && behind < STEP_MS && player.isPlaying();
        status.setTextColor(getColor(atLive ? R.color.accent_text : R.color.text));
        toLive.setVisibility(live && (behind >= STEP_MS || !player.getPlayWhenReady()) ? View.VISIBLE : View.GONE);
    }

    static String clock(long ms) {
        long s = ms / 1_000;
        return s < 3_600 ? String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60) : String.format(Locale.ROOT, "%d:%02d:%02d", s / 3_600, s / 60 % 60, s % 60);
    }

    // The TV remote

    /** Also those that a long list takes for itself. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (watching && choices.visible()) {
            handler.removeCallbacks(hideChoices);
            handler.postDelayed(hideChoices, CHOOSE_MS);
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int key, KeyEvent event) {
        if (!watching) return super.onKeyDown(key, event);
        if (choices.visible()) {
            // The panel moves with the arrows by itself.
            if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN || key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) return super.onKeyDown(key, event);
            if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
        }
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
            case KeyEvent.KEYCODE_CAPTIONS:
                if (event.getRepeatCount() > 0) return true;
                if (cast.choices().isEmpty()) break;
                overlay.setVisibility(View.GONE);
                choices.show(cast.choices());
                handler.removeCallbacks(hideChoices);
                handler.postDelayed(hideChoices, CHOOSE_MS);
                update();
                return true;
            case KeyEvent.KEYCODE_MEDIA_STOP:
                leave();
                return true;
            default:
                return super.onKeyDown(key, event);
        }
        showOverlay();
        return true;
    }

    /** First the code goes, then a panel, then the overlay, then the stream, then the app. */
    @Override
    public void onBackPressed() {
        if (codePanel.getVisibility() == View.VISIBLE) {
            reception.pairing.dismiss(System.currentTimeMillis());
            showCode(null);
        } else if (choices.visible()) {
            if (!choices.back()) hideChoices.run();
        } else if (watching && overlay.getVisibility() == View.VISIBLE && cast.player.getPlayWhenReady()) hideOverlay.run();
        else if (watching) leave();
        else super.onBackPressed();
    }
}
