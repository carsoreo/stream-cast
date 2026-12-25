package com.carsoreo.streamcast.phone;

import android.content.Context;
import android.net.Uri;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebViewClient;

import com.carsoreo.streamcast.link.Choice;
import com.carsoreo.streamcast.link.Fetch;
import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.Pairing;
import com.carsoreo.streamcast.link.Stream;
import com.carsoreo.streamcast.link.TvLink;
import com.carsoreo.streamcast.link.TvServer;
import com.carsoreo.streamcast.link.TvState;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;
import static org.robolectric.Shadows.shadowOf;

/** The phone's session with a TV's real server and tests/server/server.py. Only the browser is a stand-in: the test asks in its place. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SessionTest implements Session.Listener, TvServer.Tv {

    private static final String AGENT = "Phone/1.0";

    private final TvState state = new TvState();
    private volatile Stream onTv;
    private volatile String lastCommand = "";
    private TvServer server;
    private TvLink link;
    private Session session;
    private boolean ended;
    private boolean notSent;
    private boolean closed;
    private volatile boolean onScreen = true;
    private volatile boolean lastAgain;
    private boolean notStopped;
    private boolean over;
    private Process process;
    private String pages;

    @Before
    public void start() throws Exception {
        File script = new File(System.getProperty("server.py", ""));
        assumeTrue("no clip: run server.py once", new File(script.getParentFile(), "media/done").exists());
        try {
            process = new ProcessBuilder("python", script.getPath(), "--host", "127.0.0.1", "--port", "0").redirectErrorStream(true).start();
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

        Pairing pairing = new Pairing(new Pairing.Store() {
            private Set<String> hashes = new HashSet<>();

            @Override
            public Set<String> load() {
                return hashes;
            }

            @Override
            public void save(Set<String> hashes) {
                this.hashes = hashes;
            }
        });
        server = new TvServer(new InetSocketAddress("127.0.0.1", 0), "tv", "TV", pairing, state, this);
        String address = "127.0.0.1:" + server.port();
        link = new TvLink(address, new TvLink(address, null).pair(pairing.begin(System.currentTimeMillis())));
    }

    @After
    public void stop() {
        if (session != null) session.end(true);
        if (server != null) server.close();
        if (process != null) process.destroy();
    }

    /** Opens a page as the browser would; the link in it is what the page would ask for. */
    private String open(String mode) throws IOException {
        URLConnection page = new URL(pages + "/watch/" + mode).openConnection();
        page.setRequestProperty("User-Agent", AGENT);
        String cookie = CookieManager.getInstance().getCookie(pages);
        if (cookie != null) page.setRequestProperty("Cookie", cookie);
        String html = new String(page.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        CookieManager.getInstance().setCookie("http://127.0.0.1/", page.getHeaderField("Set-Cookie").split(";")[0]);
        Matcher link = Pattern.compile("'(http://[^']+)'").matcher(html);
        assertTrue(link.find());
        return link.group(1);
    }

    private Map<String, String> sent() {
        return Map.of("Referer", pages + "/", "User-Agent", AGENT);
    }

    private void cast(String mode, long linkAge) throws Exception {
        Found found = new Found("app");
        String url = open(mode);
        Found.Item item = found.request(url, sent(), CookieManager.getInstance().getCookie(url), 0);
        Context context = RuntimeEnvironment.getApplication();
        session = new Session(context, link, found.stream(item, "1", "Title"), System.currentTimeMillis() - linkAge, pages + "/watch/" + mode, null, false, this);
        until(() -> onTv != null && session.state != null);
    }

    private static int status(Stream stream) throws IOException {
        try (Fetch.Answer answer = Fetch.get(stream.url, Fetch.with(stream), null)) {
            return answer.status;
        }
    }

    private static void until(BooleanSupplier so) throws InterruptedException {
        long end = System.nanoTime() + 10_000_000_000L;
        while (!so.getAsBoolean()) {
            if (System.nanoTime() > end) throw new AssertionError("too slow");
            Thread.sleep(10);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10));
        }
    }

    /** What the hidden browser is told when the page asks for something. */
    private Object ask(String url) {
        WebViewClient client = shadowOf(session.refresher.web).getWebViewClient();
        return client.shouldInterceptRequest(session.refresher.web, new WebResourceRequest() {
            @Override
            public Uri getUrl() {
                return Uri.parse(url);
            }

            @Override
            public boolean isForMainFrame() {
                return false;
            }

            @Override
            public boolean isRedirect() {
                return false;
            }

            @Override
            public boolean hasGesture() {
                return false;
            }

            @Override
            public String getMethod() {
                return "GET";
            }

            @Override
            public Map<String, String> getRequestHeaders() {
                return sent();
            }
        });
    }

    @Test
    public void aFreshLinkFromTheHiddenPage() throws Exception {
        cast("live", 0);
        Stream old = onTv;
        assertEquals(200, status(old));
        state.needLink(403, 60_000);
        until(() -> session.refresher != null);
        assertEquals(pages + "/watch/live", shadowOf(session.refresher.web).getLastLoadedUrl());
        String fresh = open("live");
        assertNull("the page itself loads", ask(pages + "/player.js"));
        assertNotNull("no sound on the phone", ask("http://127.0.0.1:1/spot.mp4"));
        assertNotNull("the link stays unused", ask(fresh));
        until(() -> onTv != old);
        assertEquals(fresh, onTv.url);
        assertEquals("1", onTv.id);
        assertEquals(200, status(onTv));
        assertNull(session.refresher);
        until(() -> session.state.isNull("need"));
        assertFalse(session.state.getBoolean("relayed"));
    }

    @Test
    public void throughThePhoneWhenOnlyTheTvIsRefused() throws Exception {
        cast("live", 1_000);
        Stream direct = onTv;
        state.needLink(403, 0);
        until(() -> onTv != direct);
        assertTrue(onTv.headers.isEmpty() && onTv.hosts.isEmpty());
        assertTrue(onTv.url, onTv.url.startsWith("http://127.0.0.1:") && onTv.url.endsWith("/master.m3u8"));
        assertEquals(200, status(onTv));
        until(() -> session.state.optBoolean("relayed"));
    }

    @Test
    public void thePageAsksForNothing() throws Exception {
        cast("live", 0);
        state.needLink(403, 60_000);
        until(() -> session.refresher != null);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(41));
        until(() -> lastCommand.equals("nolink"));
        assertTrue(session.noLink);
        assertFalse(ended);
    }

    @Test
    public void stoppedOnTheTv() throws Exception {
        cast("live", 0);
        state.stopped();
        until(() -> ended);
        assertFalse(notSent);
    }

    @Test
    public void stopOnlyEndsItWhenTheTvKnows() throws Exception {
        cast("live", 0);
        session.stop();
        until(() -> ended);
        assertEquals("stop", lastCommand);
    }

    @Test
    public void stopWithoutTheTvIsNotTheEndOfIt() throws Exception {
        cast("live", 0);
        server.close();
        session.stop();
        until(() -> notStopped);
        assertFalse("for another try", ended);
        session.stop();
        until(() -> ended);
        assertFalse("kept for later", over);
    }

    @Test
    public void goesOnAfterTheAppWasClosed() throws Exception {
        cast("bound", 1_000);
        Stream direct = onTv;
        state.needLink(403, 0);
        until(() -> onTv != direct && session.state.optBoolean("relayed"));
        Stream relayed = onTv;
        org.json.JSONObject saved = new org.json.JSONObject(session.save().toString());
        session.end(false);
        assertEquals("1", state.after(0, 0).optString("id"));
        session = new Session(RuntimeEnvironment.getApplication(), link, Stream.parse(saved.getJSONObject("stream")), saved.getLong("linkAt"), saved.getString("page"), null, true, this);
        until(() -> onTv != relayed);
        assertEquals("1", onTv.id);
        assertEquals("by way of the new relay", 200, status(onTv));
    }

    @Test
    public void theAppOnTheTvWasLeft() throws Exception {
        cast("live", 0);
        state.away();
        until(() -> session.away());
        assertFalse("nobody asked for it", ended);
        assertEquals("Closed on the TV", CastService.words(RuntimeEnvironment.getApplication(), session));
        onTv = null;
        session.bring();
        until(() -> onTv != null && !session.away());
        assertFalse("not a new link, but a wish to see it", lastAgain);
        assertEquals("1", onTv.id);
    }

    @Test
    public void thePhoneDoesNotWaitForeverForATvThatWasLeft() throws Exception {
        cast("live", 0);
        state.away();
        until(() -> session.away());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(4));
        state.relayed(true);          // so that the TV says something
        until(() -> ended);
        assertFalse("found again when the app is opened", over);
    }

    @Test
    public void theTvMayNotOpenByItself() throws Exception {
        onScreen = false;
        Found found = new Found("app");
        Found.Item item = found.request("https://a.example/a.m3u8", sent(), null, 0);
        session = new Session(RuntimeEnvironment.getApplication(), link, found.stream(item, "1", ""), 0, "https://a.example/", null, false, this);
        until(() -> ended);
        assertTrue(notSent && closed);
    }

    @Test
    public void choices() throws Exception {
        cast("live", 0);
        assertEquals(List.of(), session.choices());
        state.choices(Choice.toJson(List.of(new Choice(Choice.AUDIO, List.of(new Choice.Option("en", "English"), new Choice.Option("de", "Deutsch")), "en"))));
        until(() -> !session.choices().isEmpty());
        assertEquals("English", session.choices().get(0).nowName());
        session.choose(Choice.AUDIO, "de");
        until(() -> lastCommand.equals("audio de"));
        state.away();
        until(() -> session.away());
        assertEquals("nothing to choose while nobody sees it", List.of(), session.choices());
    }

    @Test
    public void noTv() throws Exception {
        server.close();
        Found found = new Found("app");
        Found.Item item = found.request("https://a.example/a.m3u8", sent(), null, 0);
        session = new Session(RuntimeEnvironment.getApplication(), link, found.stream(item, "1", ""), 0, "https://a.example/", null, false, this);
        until(() -> ended);
        assertTrue(notSent);
    }

    @Override
    public void changed() {
    }

    @Override
    public void notSent(boolean closed) {
        notSent = true;
        this.closed = closed;
    }

    @Override
    public void notStopped() {
        notStopped = true;
    }

    @Override
    public void renewed() {
    }

    @Override
    public void ended(boolean over) {
        ended = true;
        this.over = over;
    }

    @Override
    public boolean play(Stream stream, boolean again, boolean relayed) {
        if (!onScreen) return false;
        lastAgain = again;
        onTv = stream;
        state.opened(stream, relayed);
        return true;
    }

    @Override
    public boolean command(String what, long ms) {
        lastCommand = what;
        return true;
    }

    @Override
    public boolean choose(String kind, String id) {
        lastCommand = kind + " " + id;
        return true;
    }

    @Override
    public boolean onScreen() {
        return onScreen;
    }

    @Override
    public void showCode(String code) {
    }

    @Test
    public void whereAFilmGoesOn() {
        List<long[]> places = List.of(new long[]{12_000, 30_000}, new long[]{600_000, 5_400_000});
        assertEquals("the film, not the advertising before it", 600_000, Session.place(places, 5_402_000));
        assertEquals(12_000, Session.place(places, 30_000));
        assertEquals("another film", 0, Session.place(places, 3_000_000));
        assertEquals("just begun", 0, Session.place(List.of(new long[]{4_000, 5_400_000}), 5_400_000));
        assertEquals("nearly over", 0, Session.place(List.of(new long[]{5_395_000, 5_400_000}), 5_400_000));
    }

    @Test
    public void theReportHoldsNoKeys() {
        assertEquals("cdn.example/…/12345.m3u8", Report.stream("https://cdn.example/live/john/s3cretPw9/12345.m3u8?token=secret"));
        assertEquals("cdn.example/…/….m3u8", Report.stream("https://cdn.example/eyJhbGciOiJIUzI1NiJ9abc123.m3u8"));
        assertEquals("page.example/s/…/live", Report.place("https://page.example/s/1766500000000-abcdef0123456789abcdef01/live"));
        assertEquals("page.example/…", Report.place("https://page.example/abcdefghijklmnopqrstuvwxyz"));
        assertEquals("page.example/watch/north-vs-south-2026", Report.place("https://page.example/watch/north-vs-south-2026#x"));
        assertEquals("?", Report.place("blob:https://a.example/1"));
    }
}
