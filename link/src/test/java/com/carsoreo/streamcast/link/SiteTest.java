package com.carsoreo.streamcast.link;

import org.junit.After;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/** Against tests/server/server.py: the phone opens the page, the TV gets what the phone caught. Skipped without Python or the clip. */
public class SiteTest {

    private static final String AGENT = "Phone/1.0";
    private Process process;
    private String pages;

    private void start(String... options) throws Exception {
        File script = new File(System.getProperty("server.py", ""));
        assumeTrue("no clip: run server.py once", new File(script.getParentFile(), "media/done").exists());
        List<String> command = new java.util.ArrayList<>(List.of("python", script.getPath(), "--host", "127.0.0.1", "--port", "0"));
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

    @After
    public void stop() {
        if (process != null) process.destroy();
    }

    private String cookie;

    /** What the phone's browser does: opens the page, and the page asks for its stream. */
    private Found open(String mode) throws IOException {
        URLConnection page = new URL(pages + "/watch/" + mode).openConnection();
        page.setRequestProperty("User-Agent", AGENT);
        if (cookie != null) page.setRequestProperty("Cookie", cookie);
        String html = TvLink.read(page.getInputStream(), 100_000);
        cookie = page.getHeaderField("Set-Cookie").split(";")[0];
        Matcher link = Pattern.compile("'(http://[^']+)'").matcher(html);
        assertTrue(link.find());
        Found found = new Found("app");
        found.request(link.group(1), Map.of("Referer", pages + "/", "User-Agent", AGENT), cookie, 0);
        return found;
    }

    private static String text(String url, Fetch.Headers headers) throws IOException {
        try (Fetch.Answer answer = Fetch.get(url, headers, null)) {
            assertEquals(200, answer.status);
            return TvLink.read(answer.body, 1 << 20);
        }
    }

    private static byte[] bytes(String url, Fetch.Headers headers, String range) throws IOException {
        try (Fetch.Answer answer = Fetch.get(url, headers, range)) {
            assertEquals(range == null ? 200 : 206, answer.status);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            answer.body.transferTo(out);
            return out.toByteArray();
        }
    }

    private static int status(String url, Fetch.Headers headers) throws IOException {
        try (Fetch.Answer answer = Fetch.get(url, headers, null)) {
            return answer.status;
        }
    }

    private static String first(String playlist, String base) {
        for (String line : playlist.split("\n")) if (!line.isEmpty() && !line.startsWith("#")) return Urls.resolve(base, line);
        throw new AssertionError("empty playlist");
    }

    /** The playlist of a quality, its key and a segment: decrypted, it has to be a transport stream. */
    private static void watchEncrypted(String url, Fetch.Headers headers) throws Exception {
        String list = first(text(url, headers), url);
        String playlist = text(list, headers);
        Matcher key = Pattern.compile("URI=\"([^\"]+)\",IV=0x(\\w+)").matcher(playlist);
        assertTrue(key.find());
        byte[] iv = new byte[16];
        for (int i = 0; i < 16; i++) iv[i] = (byte) Integer.parseInt(key.group(2).substring(2 * i, 2 * i + 2), 16);
        Cipher aes = Cipher.getInstance("AES/CBC/PKCS5Padding");
        aes.init(Cipher.DECRYPT_MODE, new SecretKeySpec(bytes(Urls.resolve(list, key.group(1)), headers, null), "AES"), new IvParameterSpec(iv));
        byte[] segment = aes.doFinal(bytes(first(playlist, list), headers, null));
        assertEquals(0, segment.length % 188);
        for (int i = 0; i < segment.length; i += 188) assertEquals(0x47, segment[i]);
    }

    @Test
    public void playlistKeyAndSegmentsWithWhatThePageSent() throws Exception {
        start();
        Found found = open("aes");
        Stream stream = found.stream(found.all().get(0), "1", "");
        watchEncrypted(stream.url, Fetch.with(stream));
        Stream bare = new Stream("1", stream.url, stream.kind, "", Map.of("User-Agent", AGENT, "Referer", pages + "/"), Map.of());
        assertEquals("without the cookie", 403, status(bare.url, Fetch.with(bare)));
    }

    @Test
    public void byWayOfThePhone() throws Exception {
        start();
        Found found = open("aes");
        Stream stream = found.stream(found.all().get(0), "1", "");
        try (Relay relay = new Relay(InetAddress.getByName("127.0.0.1"))) {
            Stream through = relay.through(stream, Fetch.with(stream));
            assertEquals("the TV gets no headers", Map.of(), through.headers);
            assertEquals(Map.of(), through.hosts);
            watchEncrypted(through.url, Fetch.with(through));
            assertNull(relay.target("/wrong/0/x"));
            assertNull(relay.target(Urls.pathAndQuery(through.url).replace("/0/", "/7/")));
            assertEquals(404, status(through.url.replace("/0/", "/7/"), Fetch.with(through)));
        }
    }

    @Test
    public void partsOfAFileByWayOfThePhone() throws Exception {
        start();
        Found found = open("file");
        Stream stream = found.stream(found.all().get(0), "1", "");
        try (Relay relay = new Relay(InetAddress.getByName("127.0.0.1"))) {
            Stream through = relay.through(stream, Fetch.with(stream));
            byte[] whole = bytes(stream.url, Fetch.with(stream), null);
            assertArrayEquals(whole, bytes(through.url, Fetch.with(through), null));
            assertArrayEquals(Arrays.copyOfRange(whole, 1_000, 2_000), bytes(through.url, Fetch.with(through), "bytes=1000-1999"));
        }
    }

    @Test
    public void dashByWayOfThePhone() throws Exception {
        start();
        Found found = open("dash");
        Stream stream = found.stream(found.all().get(0), "1", "");
        try (Relay relay = new Relay(InetAddress.getByName("127.0.0.1"))) {
            Stream through = relay.through(stream, Fetch.with(stream));
            assertTrue(text(through.url, Fetch.with(through)).contains("<MPD"));
            assertTrue(bytes(Urls.resolve(through.url, "init-stream0.m4s"), Fetch.with(through), null).length > 100);
        }
    }

    @Test
    public void onlyWhatPlaysCountsAsAStream() throws Exception {
        start();
        for (String mode : new String[]{"live", "aes", "vod", "dash", "file", "bound"}) assertTrue(mode, plays(mode));
        for (String mode : new String[]{"gone", "frozen", "page", "drm"}) assertFalse(mode, plays(mode));
        Found found = open("live");
        Stream stream = found.stream(found.all().get(0), "1", "");
        assertFalse("a page out there with an address at home", StreamProbe.plays(stream, "https://hub.example/", () -> false));
        assertFalse("stopped", StreamProbe.plays(stream, pages, () -> true));
        Stream bare = new Stream("1", stream.url, stream.kind, "", Map.of(), Map.of());
        assertFalse("without the headers", StreamProbe.plays(bare, pages, () -> false));
    }

    private boolean plays(String mode) throws IOException {
        Found found = open(mode);
        return StreamProbe.plays(found.stream(found.all().get(0), "1", ""), pages, () -> false);
    }

    /** The whole way round: a link runs out, the TV says so, the phone opens the page again, the TV goes on. */
    @Test
    public void aFreshLinkWhenTheOldOneRunsOut() throws Exception {
        start("--expires", "3", "--refuse-with", "410");
        TvState state = new TvState();
        Pairing pairing = new Pairing(new PairingTest.Memory());
        Stream[] onTv = new Stream[1];
        TvServer.Tv tv = new TvServer.Tv() {
            @Override
            public boolean play(Stream stream, boolean again, boolean relayed) {
                onTv[0] = stream;
                state.opened(stream, relayed);
                return true;
            }

            @Override
            public boolean command(String what, long ms) {
                return true;
            }

            @Override
            public boolean choose(String kind, String id) {
                return true;
            }

            @Override
            public boolean onScreen() {
                return true;
            }

            @Override
            public void showCode(String code) {
            }
        };
        try (TvServer server = new TvServer(new InetSocketAddress("127.0.0.1", 0), "tv", "TV", pairing, state, tv)) {
            String address = "127.0.0.1:" + server.port();
            TvLink phone = new TvLink(address, new TvLink(address, null).pair(pairing.begin(System.currentTimeMillis())));
            Found found = open("live");
            phone.play(found.stream(found.all().get(0), "1", ""), false, false);
            Stream old = onTv[0];
            assertEquals(200, status(old.url, Fetch.with(old)));
            ProtocolTest.sleep(3_500);
            int refused = status(old.url, Fetch.with(old));
            assertEquals(410, refused);
            assertEquals(Recovery.Step.ASK_PHONE, new Recovery().next(Recovery.ofStatus(refused), 3_000, 3_000));
            state.needLink(refused, 3_000);

            long playedMs = phone.state(0, 5).getJSONObject("need").getLong("playedMs");
            assertEquals(Fallback.Step.FRESH, new Fallback().next(playedMs, false, 3_500));
            Found again = open("live");
            Found.Item fresh = Found.successor(old.url, old.kind, again.all());
            phone.play(again.stream(fresh, "1", ""), true, false);
            assertNotEquals(old.url, onTv[0].url);
            assertEquals(200, status(onTv[0].url, Fetch.with(onTv[0])));
            assertTrue(phone.state(0, 0).isNull("need"));
        }
    }
}
