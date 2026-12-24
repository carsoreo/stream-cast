package com.carsoreo.streamcast.tv;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.os.Looper;
import android.view.Surface;

import androidx.media3.common.C;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.test.utils.CapturingRenderersFactory;
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.TvState;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;
import static org.robolectric.Shadows.shadowOf;

/** The real player, with decoders that only pass on what they get, against tests/server/server.py. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PlayerTest implements CastPlayer.Screen {

    private static final String AGENT = "Phone/1.0";

    @Rule
    public final ShadowMediaCodecConfig codecs = ShadowMediaCodecConfig.forAllSupportedMimeTypes();

    private final TvState state = new TvState();
    private CastPlayer cast;
    private String error;
    private Process process;
    private String pages;
    private String cookie;

    @Before
    public void player() {
        Context context = RuntimeEnvironment.getApplication();
        ExoPlayer player = new ExoPlayer.Builder(context, new CapturingRenderersFactory(context)).build();
        player.setVideoSurface(new Surface(new SurfaceTexture(1)));
        cast = new CastPlayer(player, state, this);
    }

    @After
    public void stop() {
        cast.release();
        if (process != null) process.destroy();
    }

    @Override
    public void update() {
    }

    @Override
    public void failed(int text, Object... values) {
        error = RuntimeEnvironment.getApplication().getString(text, values);
        state.failed(error);
    }

    @Override
    public void ended() {
        cast.stop();
    }

    private void site(String... options) throws Exception {
        File script = new File(System.getProperty("server.py", ""));
        assumeTrue("no clip: run server.py once", new File(script.getParentFile(), "media/done").exists());
        List<String> command = new ArrayList<>(List.of("python", script.getPath(), "--host", "127.0.0.1", "--port", "0"));
        command.addAll(Arrays.asList(options));
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
        } catch (IOException e) {
            assumeTrue("no Python", false);
        }
        BufferedReader out = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        Matcher m = Pattern.compile("Pages on port (\\d+), .*").matcher(out.readLine());
        assertTrue(m.matches());
        pages = "http://127.0.0.1:" + m.group(1);
        Thread drain = new Thread(() -> out.lines().forEach(line -> { }));
        drain.setDaemon(true);
        drain.start();
    }

    private Stream open(String mode) throws IOException {
        URLConnection page = new URL(pages + "/watch/" + mode).openConnection();
        page.setRequestProperty("User-Agent", AGENT);
        if (cookie != null) page.setRequestProperty("Cookie", cookie);
        String html = new String(page.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        cookie = page.getHeaderField("Set-Cookie").split(";")[0];
        Matcher link = Pattern.compile("'(http://[^']+)'").matcher(html);
        assertTrue(link.find());
        Found found = new Found("app");
        found.request(link.group(1), Map.of("Referer", pages + "/", "User-Agent", AGENT), cookie, 0);
        return found.stream(found.all().get(0), "1", mode);
    }

    private void play(Stream stream, boolean again) {
        state.opened(stream, false);
        cast.play(stream, again);
    }

    /** The desktop's stand-in for the sound output stands still after a jump or a pause, and the picture waits for it. */
    private void withoutSound() {
        cast.player.setTrackSelectionParameters(cast.player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build());
    }

    /** Lets the player's clock run with the real one until it is so. */
    private void until(String what, int seconds, BooleanSupplier so) throws InterruptedException {
        long end = System.nanoTime() + seconds * 1_000_000_000L;
        long last = System.nanoTime();
        while (!so.getAsBoolean()) {
            if (System.nanoTime() > end) throw new AssertionError(what + ": " + now() + " " + error + " " + cast.player.getPlayerError());
            Thread.sleep(5);
            long ms = (System.nanoTime() - last) / 1_000_000;
            last += ms * 1_000_000;
            ShadowSystemClock.advanceBy(Duration.ofMillis(ms));
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    private JSONObject now() {
        return state.after(0, 0);
    }

    private boolean plays() {
        return now().optString("state").equals("playing");
    }

    private void playsFor(int ms) throws InterruptedException {
        until("playing", 15, this::plays);
        long from = cast.player.getCurrentPosition();
        int window = cast.player.getCurrentMediaItemIndex();
        long start = System.nanoTime();
        until("moving", 15, () -> System.nanoTime() - start > ms * 1_000_000L && plays());
        assertTrue(from + " to " + cast.player.getCurrentPosition(), window == cast.player.getCurrentMediaItemIndex());
    }

    @Test
    public void live() throws Exception {
        site();
        play(open("live"), false);
        playsFor(5_000);
        assertTrue(now().getBoolean("live"));
        assertTrue("near the live edge: " + cast.behindMs(), cast.behindMs() < 5_000);
        assertEquals(null, error);
    }

    @Test
    public void liveEncrypted() throws Exception {
        site();
        play(open("aes"), false);
        playsFor(5_000);
        assertEquals(null, error);
    }

    @Test
    public void dashAndFile() throws Exception {
        site();
        withoutSound();
        for (String mode : new String[]{"dash", "file", "vod"}) {
            play(open(mode), false);
            playsFor(1_500);
            assertTrue(mode, Math.abs(now().getLong("durationMs") - 60_000) < 1_000);
            cast.seek(30_000);
            until("after the jump", 10, () -> plays() && now().optLong("positionMs") > 30_500);
        }
        assertEquals(null, error);
    }

    @Test
    public void aLiveLinkRunsOutAndAFreshOneTakesOver() throws Exception {
        site("--expires", "6");
        play(open("live"), false);
        for (int i = 0; i < 2; i++) {
            until("asks the phone", 20, () -> !now().isNull("need"));
            JSONObject need = now().getJSONObject("need");
            assertEquals(403, need.getInt("status"));
            assertTrue(need.toString(), need.getLong("playedMs") > 0);
            assertTrue("the buffer still plays", plays());
            play(open("live"), true);
            playsFor(2_000);
        }
        assertEquals(null, error);
    }

    @Test
    public void aFileGoesOnWhereItWas() throws Exception {
        site("--expires", "3", "--refuse-with", "410");
        play(open("vod"), false);
        playsFor(3_500);
        cast.seek(57_000);          // further than the player has loaded
        until("asks the phone", 20, () -> !now().isNull("need"));
        play(open("vod"), true);
        until("playing", 15, this::plays);
        assertTrue("" + now(), now().getLong("positionMs") >= 57_000);
    }

    @Test
    public void theEndOfAVideo() throws Exception {
        site();
        withoutSound();
        play(open("vod"), false);
        until("playing", 15, this::plays);
        cast.seek(58_000);
        until("over", 20, () -> now().optString("state").equals("idle"));
        assertEquals(null, error);
    }

    @Test
    public void behindTheLiveWindow() throws Exception {
        site("--window", "3", "--expires", "900");
        withoutSound();
        play(open("live"), false);
        playsFor(1_000);
        cast.pause();
        long start = System.nanoTime();
        until("longer than the player loads ahead", 90, () -> System.nanoTime() - start > 75_000_000_000L);
        assertEquals("paused", now().getString("state"));
        cast.resume();
        until("back at the live edge", 90, () -> plays() && cast.behindMs() < 8_000);
        playsFor(3_000);
        assertEquals(null, error);
    }

    @Test
    public void refusedFromTheStart() throws Exception {
        site();
        Stream stream = open("live");
        play(new Stream("1", stream.url, stream.kind, "", Map.of("User-Agent", AGENT), Map.of()), false);
        until("asks the phone", 15, () -> !now().isNull("need"));
        assertEquals(0, now().getJSONObject("need").getLong("playedMs"));
        cast.noLink();
        assertEquals("No new link. Open the page on the phone.", error);
        assertEquals("error", now().getString("state"));
    }

    @Test
    public void theSiteIsAwayForAMoment() throws Exception {
        site();
        play(open("live"), false);
        playsFor(1_000);
        process.destroy();
        until("tries again", 60, () -> cast.retrying);
        until("gives up in the end", 150, () -> error != null);
        assertEquals("Stream not reachable", error);
    }

    @Test
    public void aPageInsteadOfAStream() throws Exception {
        site();
        play(new Stream("1", pages + "/", com.carsoreo.streamcast.link.Media.Kind.HLS, "", Map.of(), Map.of()), false);
        until("says so", 15, () -> error != null);
        assertEquals("No video at this link", error);
    }

    @Test
    public void oneQualityIsMissing() throws Exception {
        site();
        play(open("hole"), false);
        playsFor(3_000);
        assertTrue("" + now(), now().isNull("need"));
        assertEquals(null, error);
    }

    @Test
    public void theNewLinkComesTooLate() throws Exception {
        site("--expires", "3");
        play(open("vod"), false);
        playsFor(3_500);
        cast.seek(57_000);
        until("asks the phone", 20, () -> !now().isNull("need"));
        cast.noLink();
        assertEquals("error", now().getString("state"));
        play(open("vod"), true);
        until("playing", 15, this::plays);
        assertTrue("" + now(), now().getLong("positionMs") >= 56_000);
    }

    @Test
    public void aListThatLooksLikeAFile() throws Exception {
        site();
        withoutSound();
        Stream stream = open("vod");
        state.opened(stream, false);
        cast.play(new Stream("1", stream.url, com.carsoreo.streamcast.link.Media.Kind.FILE, "", stream.headers, stream.hosts), false);
        playsFor(1_500);
        assertEquals(null, error);
    }

    @Test
    public void aProtectedStreamSaysSo() throws Exception {
        site();
        play(open("drm"), false);
        until("says so", 15, () -> error != null);
        assertEquals("Protected stream (DRM)", error);
    }

    @Test
    public void backAfterAWhileItStandsStill() throws Exception {
        site();
        withoutSound();
        Stream stream = open("vod");
        state.opened(stream, false);
        cast.restore(stream, 20_000);
        until("paused", 15, () -> now().optString("state").equals("paused"));
        assertEquals(20_000, now().getLong("positionMs"), 500);
    }
}
