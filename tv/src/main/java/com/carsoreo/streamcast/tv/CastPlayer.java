package com.carsoreo.streamcast.tv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;

import com.carsoreo.streamcast.link.Choice;
import com.carsoreo.streamcast.link.Fetch;
import com.carsoreo.streamcast.link.Media;
import com.carsoreo.streamcast.link.Recovery;
import com.carsoreo.streamcast.link.Recovery.Problem;
import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.TvState;

import java.util.List;

/** Plays one stream and keeps it going. Everything here runs in the main thread. */
final class CastPlayer {

    interface Screen {
        /** Something on the screen may have to change; {@link CastPlayer} has the state. */
        void update();

        void failed(int text, Object... values);

        /** The video is over. */
        void ended();

        void subtitles(List<Cue> cues);
    }

    private static final int TICK_MS = 1_000;
    /** The phone has to load the page again: that takes a while. */
    private static final int PHONE_MS = 60_000;

    final ExoPlayer player;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    private final Runnable retry;
    private final Runnable noPhone;
    private final Runnable ended;
    private final TvState state;
    private final Screen screen;
    private final Timeline.Window window = new Timeline.Window();

    private TrackChoices choices = new TrackChoices();
    private Stream stream;
    private Recovery recovery = new Recovery();
    /** Counts the links, so that a late answer to an old one is not taken for one to the new. */
    private int generation;
    /** With this link, and since the last error. */
    private long playedMs;
    private long steadyMs;
    private int lastStatus;
    /** The viewer paused or went back: then being behind is no fault. */
    private boolean behindOnPurpose;
    /** Where it was when it was given up: the phone's new link may still come. */
    private long failedAt = C.TIME_UNSET;
    boolean retrying;
    boolean noSound;

    CastPlayer(Context context, TvState state, Screen screen) {
        this(new ExoPlayer.Builder(context).build(), state, screen);
    }

    CastPlayer(ExoPlayer player, TvState state, Screen screen) {
        this.player = player;
        this.state = state;
        this.screen = screen;
        noPhone = () -> fail(R.string.error_phone);
        retry = player::prepare;
        ended = () -> {
            if (player.getPlaybackState() == Player.STATE_ENDED) screen.ended();
        };
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlayerError(PlaybackException error) {
                recover(error);
            }

            @Override
            public void onEvents(Player player, Player.Events events) {
                if (player.isPlaying()) retrying = false;
                report();
                if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.getPlaybackState() == Player.STATE_ENDED) handler.post(ended);
            }

            @Override
            public void onCues(CueGroup cues) {
                if (!cues.cues.isEmpty() && choices.captions()) chosen();
                screen.subtitles(choices.subtitlesShown() ? cues.cues : List.of());
            }

            @Override
            public void onTracksChanged(Tracks tracks) {
                choices.tracks(tracks);
                chosen();
                noSound = tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO, true);
                if (tracks.containsType(C.TRACK_TYPE_VIDEO) && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, true)) fail(isProtected(tracks) ? R.string.error_protected : R.string.error_format);
            }
        });
    }

    private static boolean isProtected(Tracks tracks) {
        for (Tracks.Group group : tracks.getGroups()) {
            for (int i = 0; group.getType() == C.TRACK_TYPE_VIDEO && i < group.length; i++) if (group.getTrackSupport(i) == C.FORMAT_UNSUPPORTED_DRM) return true;
        }
        return false;
    }

    /** @param again the same stream with a new link: go on where it was, or at the live edge */
    void play(Stream stream, boolean again) {
        if (!again) choices = new TrackChoices();
        play(stream, again, C.TIME_UNSET, false);
    }

    /** After the app was away: where it was, and as it was. */
    void restore(Stream stream, long at, boolean paused, TrackChoices choices) {
        this.choices = choices;
        play(stream, false, at, paused);
    }

    /** What can be chosen now, and what is on. */
    List<Choice> choices() {
        return choices.list();
    }

    /** To go on later as it was. */
    TrackChoices keepChoices() {
        return choices;
    }

    void choose(String kind, String id) {
        if (!choices.choose(kind, id)) return;
        chosen();
        screen.subtitles(List.of());          // those on the screen are from the track before
        screen.update();
    }

    private void chosen() {
        TrackSelectionParameters now = choices.apply(player.getTrackSelectionParameters());
        if (!now.equals(player.getTrackSelectionParameters())) player.setTrackSelectionParameters(now);
        state.choices(Choice.toJson(choices.list()));
    }

    private void play(Stream stream, boolean again, long at, boolean paused) {
        handler.removeCallbacks(noPhone);
        handler.removeCallbacks(retry);
        long position = !again ? at : player.getCurrentMediaItem() == null ? failedAt : place();
        failedAt = C.TIME_UNSET;
        if (!again) {
            recovery = new Recovery();
            player.stop();          // with the decoder of the stream before, some devices also keep the shape of its picture
            player.setPlayWhenReady(!paused);
            player.setTrackSelectionParameters(choices.apply(player.getTrackSelectionParameters()));
        }
        this.stream = stream;
        playedMs = steadyMs = 0;
        retrying = false;
        noSound = false;
        behindOnPurpose = false;
        int current = ++generation;
        StreamSource.Factory source = new StreamSource.Factory(Fetch.with(stream), status -> handler.post(() -> refusedEarly(current, status)));
        MediaItem item = new MediaItem.Builder().setUri(stream.url).setMimeType(mime(stream.kind)).build();
        player.setMediaSource(new DefaultMediaSourceFactory(source).setLoadErrorHandlingPolicy(new Policy()).createMediaSource(item), position);
        player.prepare();
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, TICK_MS);
        report();
    }

    private static String mime(Media.Kind kind) {
        return kind == Media.Kind.HLS ? MimeTypes.APPLICATION_M3U8 : kind == Media.Kind.DASH ? MimeTypes.APPLICATION_MPD : null;
    }

    void pause() {
        behindOnPurpose = true;
        player.pause();
    }

    void resume() {
        player.play();
    }

    void toLive() {
        if (!player.isCurrentMediaItemLive()) return;
        behindOnPurpose = false;
        player.seekToDefaultPosition();
        player.play();
    }

    void seek(long ms) {
        if (!player.isCurrentMediaItemSeekable()) return;
        if (player.isCurrentMediaItemLive() && ms >= player.getCurrentPosition() + behindMs()) {
            // The window ends later than where a live stream is played: nothing is loaded there yet.
            behindOnPurpose = false;
            player.seekToDefaultPosition();
            return;
        }
        long end = player.getDuration();
        behindOnPurpose = true;
        player.seekTo(Math.max(0, end == C.TIME_UNSET ? ms : Math.min(ms, end)));
    }

    /** The phone could not get a new link. */
    void noLink() {
        if (state.needsLink()) fail(R.string.error_no_link);
    }

    void stop() {
        halt();
        state.stopped();
        screen.update();
    }

    private void halt() {
        generation++;
        handler.removeCallbacksAndMessages(null);
        player.stop();
        player.clearMediaItems();
    }

    /** The state stays as it is: the phone hears of a stop from {@link #stop} only. */
    void release() {
        halt();
        player.release();
    }

    /** Where to go on later; not set for a live stream, or before anybody knows whether it is one. */
    long place() {
        return player.isCurrentMediaItemLive() || player.getCurrentPosition() == 0 ? C.TIME_UNSET : player.getCurrentPosition();
    }

    /** How far the picture is behind the place a live stream starts at. */
    long behindMs() {
        Timeline timeline = player.getCurrentTimeline();
        if (timeline.isEmpty() || !player.isCurrentMediaItemLive()) return 0;
        long edge = timeline.getWindow(player.getCurrentMediaItemIndex(), window).getDefaultPositionMs();
        return edge == C.TIME_UNSET ? 0 : Math.max(0, edge - player.getCurrentPosition());
    }

    private void tick() {
        handler.postDelayed(tick, TICK_MS);
        if (player.isPlaying()) {
            playedMs += TICK_MS;
            steadyMs += TICK_MS;
            if (Recovery.tooFarBehind(behindMs(), behindOnPurpose)) player.seekToDefaultPosition();
        }
        report();
    }

    private void report() {
        String now = player.isPlaying() ? "playing" : !player.getPlayWhenReady() && player.getPlaybackState() == Player.STATE_READY
                || player.getPlaybackState() == Player.STATE_ENDED ? "paused" : "loading";
        long duration = player.getDuration();
        boolean live = player.isCurrentMediaItemLive();
        state.playing(now, live, live || duration == C.TIME_UNSET ? -1 : duration);
        state.at(player.getCurrentPosition(), behindMs());
        screen.update();
    }

    /** The buffer still plays on: the new link may be here before it is empty. */
    private void refusedEarly(int from, int status) {
        if (from != generation || playedMs == 0 || state.needsLink()) return;
        lastStatus = status;
        if (next(Problem.REFUSED) == Recovery.Step.ASK_PHONE) ask(status);
    }

    private Recovery.Step next(Problem problem) {
        long steady = steadyMs;
        steadyMs = 0;
        return recovery.next(problem, playedMs, steady);
    }

    private void ask(int status) {
        state.needLink(status, playedMs);
        handler.removeCallbacks(noPhone);
        handler.postDelayed(noPhone, PHONE_MS);
        screen.update();
    }

    private void recover(PlaybackException error) {
        if (state.needsLink()) return;          // asked for already
        int status = 0;
        for (Throwable cause = error.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpDataSource.InvalidResponseCodeException) status = ((HttpDataSource.InvalidResponseCodeException) cause).responseCode;
        }
        if (status != 0) lastStatus = status;
        Problem problem = Problems.of(error.errorCode, status);
        if (stream.kind == Media.Kind.FILE && playedMs == 0 && (problem == Problem.NOT_VIDEO || problem == Problem.FORMAT)) {
            // The phone could not tell: its address looked like that of a file.
            play(new Stream(stream.id, stream.url, Media.Kind.HLS, stream.title, stream.headers, stream.hosts), false, C.TIME_UNSET, !player.getPlayWhenReady());
            return;
        }
        switch (next(problem)) {
            case TO_LIVE:
                behindOnPurpose = false;
                player.seekToDefaultPosition();
                player.prepare();
                break;
            case RETRY:
                retrying = true;
                handler.postDelayed(retry, recovery.waitMs());
                break;
            case ASK_PHONE:
                ask(status);
                break;
            default:
                if (problem == Problem.REFUSED) fail(R.string.error_refused, lastStatus);
                else if (problem == Problem.NETWORK || problem == Problem.BEHIND_LIVE) fail(R.string.error_network);
                else if (problem == Problem.NOT_VIDEO) fail(R.string.error_not_video);
                else if (problem == Problem.FORMAT || problem == Problem.DECODER) fail(R.string.error_format);
                else if (problem == Problem.PROTECTED) fail(R.string.error_protected);
                else fail(R.string.error_other, error.getErrorCodeName().replace("ERROR_CODE_", ""));
        }
        screen.update();
    }

    private void fail(int text, Object... values) {
        failedAt = place();
        halt();
        screen.failed(text, values);
        screen.update();
    }

    /** A refused link is a matter for the phone at once: no retries, and no change to a lower quality. One that is missing may be a single dead quality. */
    private static final class Policy extends DefaultLoadErrorHandlingPolicy {

        private static boolean refused(LoadErrorInfo info) {
            if (!(info.exception instanceof HttpDataSource.InvalidResponseCodeException)) return false;
            int status = ((HttpDataSource.InvalidResponseCodeException) info.exception).responseCode;
            return status != 404 && Recovery.ofStatus(status) == Problem.REFUSED;
        }

        @Override
        public LoadErrorHandlingPolicy.FallbackSelection getFallbackSelectionFor(FallbackOptions options, LoadErrorInfo info) {
            return refused(info) ? null : super.getFallbackSelectionFor(options, info);
        }

        @Override
        public long getRetryDelayMsFor(LoadErrorInfo info) {
            return refused(info) ? C.TIME_UNSET : super.getRetryDelayMsFor(info);
        }
    }
}
