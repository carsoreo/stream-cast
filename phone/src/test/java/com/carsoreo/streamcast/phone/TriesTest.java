package com.carsoreo.streamcast.phone;

import android.os.Looper;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.Media;
import com.carsoreo.streamcast.link.OnNow;
import com.carsoreo.streamcast.link.Stream;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

/** Which page's stream goes to the TV, and when the next one's turn comes. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TriesTest implements Tries.Memory, Tries.Tv {

    private final Map<String, LinkCheck.Done> open = new LinkedHashMap<>();
    private final List<String> done = new ArrayList<>();
    private final Set<String> known = new java.util.HashSet<>();
    private Tries tries;

    private void begin(String... urls) {
        List<OnNow.Way> ways = new ArrayList<>();
        for (String url : urls) ways.add(new OnNow.Way(url, "https://hub.example/", "North vs South", "", true, 0, 0, 0, Set.of("https://hub.example/")));
        tries = new Tries("North vs South", ways, (url, from, then) -> {
            open.put(url, then);
            return () -> open.remove(url);
        }, this);
        tries.begin(this);
    }

    @Override
    public Tries.Known stream(OnNow.Way way, String id, String title) {
        return known.contains(way.url) ? new Tries.Known(new Stream(id, way.url + ".m3u8", Media.Kind.HLS, title, Map.of(), Map.of()), 7) : null;
    }

    @Override
    public void tried(OnNow.Way way, boolean worked) {
        done.add((worked ? "worked " : "failed ") + way.url.charAt(8));
    }

    @Override
    public void gone(OnNow.Way way) {
        done.add("gone " + way.url.charAt(8));
    }

    @Override
    public void play(Stream stream, long linkAt, OnNow.Way way) {
        assertEquals("North vs South", stream.title);
        done.add("play " + way.url.charAt(8));
    }

    @Override
    public void changed() {
    }

    @Override
    public void nothing() {
        done.add("nothing");
    }

    private String done() {
        String all = String.join(", ", done);
        done.clear();
        return all;
    }

    private static final String A = "https://a.example/1", B = "https://b.example/1", C = "https://c.example/1";

    private void found(String url) {
        Found found = new Found("app");
        open.remove(url).done(found, found.request(url + ".m3u8", Map.of(), null, 0), false, null);
    }

    @Test
    public void aKnownStreamIsPlayedAtOnce() {
        known.add(A);
        begin(A, B);
        assertEquals("play a", done());
        tries.said(A, "loading", false);
        tries.said(A, "playing", false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(19));
        assertEquals("", done());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertEquals("worked a", done());
    }

    @Test
    public void whenOneFailsTheNextOneIsTried() {
        known.add(A);
        begin(A, B, C);
        tries.said(A, "error", true);
        assertEquals("it still waits for another link", "play a", done());
        tries.said(A, "error", false);
        tries.said(A, "error", false);
        assertEquals("failed a", done());
        assertEquals(Set.of(B, C), tries.looking());
        open.remove(B).done(null, null, false, null);
        found(C);
        assertEquals("gone b, play c", done());
        assertEquals(Set.of(), tries.looking());
        tries.said(A, "error", false);
        assertEquals("what the TV still says about the first", "", done());
        tries.said(C, "error", false);
        assertEquals("the error stays on the screen", "failed c", done());
    }

    @Test
    public void oneThatNeverBeginsIsLeftToo() {
        known.addAll(Set.of(A, B));
        begin(A, B);
        tries.said(A, "loading", false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30));
        assertEquals("play a", done());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11));
        assertEquals("failed a, play b", done());
        tries.said(B, "loading", false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(100));
        assertEquals("there is no other: the TV may go on trying", "", done());
    }

    @Test
    public void oneThatBeginsLateStays() {
        known.add(A);
        begin(A, B, C);
        tries.said(A, "loading", false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(41));
        assertEquals("play a, failed a", done());
        assertEquals(Set.of(B, C), tries.looking());
        tries.said(A, "loading", false);
        assertEquals(1, open.size());
        tries.said(A, "playing", false);
        assertEquals("the others are no longer needed", 0, open.size());
        assertEquals(Set.of(), tries.looking());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(21));
        assertEquals("worked a", done());
        tries.said(A, "error", false);
        assertEquals("but their turn may still come", Set.of(B, C), tries.looking());
    }

    @Test
    public void whenNoOtherHasAStreamTheLateOneStays() {
        known.add(A);
        begin(A, B);
        tries.said(A, "loading", false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(41));
        open.remove(B).done(null, null, false, null);
        tries.said(A, "loading", false);
        tries.said(A, "playing", false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(21));
        assertEquals("play a, failed a, gone b, worked a", done());
    }

    @Test
    public void anAppThatWasLeftOnTheTvIsNotBroughtBack() {
        known.addAll(Set.of(A, B));
        begin(A, B);
        tries.said(A, "loading", false);
        tries.said(A, "away", false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(100));
        assertEquals("play a", done());
        known.remove(B);
        tries.said(A, "loading", false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(41));
        assertEquals("on the screen again it counts again", 1, open.size());
        tries.said(A, "away", false);
        assertEquals(0, open.size());
    }

    @Test
    public void nothingAnywhere() {
        begin(A, B);
        open.remove(A).done(null, null, true, null);
        assertEquals("bad luck gets a second chance", Set.of(A, B), tries.looking());
        open.remove(A).done(null, null, true, null);
        open.remove(B).done(null, null, false, null);
        assertEquals("gone a, gone b, nothing", done());
    }

    @Test
    public void somethingElseWasChosen() {
        begin(A, B);
        LinkCheck.Done late = open.get(A);
        tries.cancel();
        assertEquals(0, open.size());
        late.done(null, null, false, null);
        known.add(B);
        tries.said(A, "error", false);
        assertEquals("", done());
    }
}
