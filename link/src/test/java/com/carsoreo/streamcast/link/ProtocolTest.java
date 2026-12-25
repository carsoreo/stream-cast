package com.carsoreo.streamcast.link;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Phone and TV over a real connection. */
public class ProtocolTest {

    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final TvState state = new TvState();
    private final Pairing pairing = new Pairing(new PairingTest.Memory());
    private volatile String code;
    private volatile boolean onScreen = true, opens;
    private TvServer server;
    private String address;

    @Before
    public void start() throws Exception {
        server = new TvServer(new InetSocketAddress("127.0.0.1", 0), "tv1", "Living room", pairing, state, new TvServer.Tv() {
            @Override
            public boolean play(Stream stream, boolean again, boolean relayed) {
                if (!onScreen && !opens) return false;
                calls.add("play " + stream.title + " " + again + " " + stream.headers.get("Referer"));
                state.opened(stream, relayed);
                return true;
            }

            @Override
            public boolean command(String what, long ms) {
                calls.add(what + " " + ms);
                return onScreen;
            }

            @Override
            public boolean choose(String kind, String id) {
                calls.add(kind + " " + id);
                return onScreen;
            }

            @Override
            public boolean onScreen() {
                return onScreen;
            }

            @Override
            public void showCode(String shown) {
                code = shown;
            }
        });
        address = "127.0.0.1:" + server.port();
    }

    @After
    public void stop() {
        server.close();
    }

    private TvLink paired() throws Exception {
        TvLink link = new TvLink(address, null);
        link.startPairing();
        assertNotNull(code);
        return new TvLink(address, link.pair(code));
    }

    private static Stream stream(String id) {
        return new Stream(id, "https://cdn.example/a.m3u8", Media.Kind.HLS, "Títle", Map.of("Referer", "https://page.example/"), Map.of());
    }

    private static String refused(org.junit.function.ThrowingRunnable call) {
        return assertThrows(TvLink.Refused.class, call).why;
    }

    private static int status(org.junit.function.ThrowingRunnable call) {
        return assertThrows(TvLink.Refused.class, call).status;
    }

    @Test
    public void withoutATokenNothingMoves() throws Exception {
        for (String token : new String[]{null, "", "guess", Pairing.secret()}) {
            TvLink stranger = new TvLink(address, token);
            assertEquals("pair", refused(() -> stranger.play(stream("1"), false, false)));
            assertEquals("pair", refused(() -> stranger.command("stop", 0)));
            assertEquals("pair", refused(() -> stranger.choose(Choice.AUDIO, "en")));
            assertEquals("pair", refused(() -> stranger.state(0, 0)));
            assertFalse(stranger.hello().getBoolean("paired"));
        }
        assertEquals(List.of(), calls);
    }

    @Test
    public void pairOnceThenPlay() throws Exception {
        TvLink phone = paired();
        assertNull("the code is gone from the screen", code);
        assertTrue(phone.hello().getBoolean("paired"));
        phone.play(stream("1"), false, false);
        phone.command("seek", 5_000);
        assertEquals(List.of("play Títle false https://page.example/", "seek 5000"), calls);
        assertEquals(400, status(() -> phone.command("reboot", 0)));
    }

    @Test
    public void nobodyPairsWithATvThatShowsNothing() throws Exception {
        onScreen = false;
        opens = true;
        TvLink stranger = new TvLink(address, null);
        assertEquals("closed", refused(stranger::startPairing));
        assertNull(code);
        assertNull(pairing.code(System.currentTimeMillis()));
        assertEquals("code", refused(() -> stranger.pair("0000")));
        assertEquals("tv1", stranger.hello().getString("id"));
        assertEquals("pair", refused(() -> stranger.play(stream("1"), false, false)));
        assertEquals(List.of(), calls);
    }

    @Test
    public void aTvThatDoesNotOpenByItselfSaysSo() throws Exception {
        TvLink phone = paired();
        onScreen = false;
        assertEquals("closed", refused(() -> phone.play(stream("1"), false, false)));
        assertEquals("closed", refused(() -> phone.command("resume", 0)));
        opens = true;
        phone.play(stream("1"), false, false);
        assertEquals("loading", phone.state(0, 0).getString("state"));
    }

    @Test
    public void choices() throws Exception {
        TvLink phone = paired();
        phone.play(stream("1"), false, false);
        assertEquals(List.of(), Choice.parse(phone.state(0, 0).getJSONArray("choices")));
        state.choices(Choice.toJson(List.of(new Choice(Choice.SUBTITLES, List.of(new Choice.Option(Choice.OFF, "Off"), new Choice.Option("fr", "Français")), "fr"))));
        JSONObject now = phone.state(0, 0);
        List<Choice> read = Choice.parse(now.getJSONArray("choices"));
        assertEquals("Français", read.get(0).nowName());
        state.choices(Choice.toJson(read));
        assertEquals("the same again is no change", now.getLong("version"), phone.state(0, 0).getLong("version"));
        phone.choose(read.get(0).kind, "fr");
        assertEquals("subtitles fr", calls.get(1));
        for (String[] wrong : new String[][]{{"brightness", "1"}, {"audio", ""}, {"audio", "x".repeat(400)}}) assertEquals(400, status(() -> phone.choose(wrong[0], wrong[1])));
        phone.play(stream("1"), true, false);
        assertEquals("a new link has the same", 1, phone.state(0, 0).getJSONArray("choices").length());
        phone.play(stream("2"), false, false);
        assertEquals("another stream has not", 0, phone.state(0, 0).getJSONArray("choices").length());
    }

    @Test
    public void theAppWasLeft() throws Exception {
        TvLink phone = paired();
        state.away();
        assertFalse("nothing was on", phone.state(0, 0).getBoolean("away"));
        phone.play(stream("1"), false, false);
        state.playing("playing", false, 60_000);
        state.needLink(403, 1_000);
        state.away();
        state.playing("loading", false, 60_000);          // the last word of a player that is being closed
        JSONObject now = phone.state(0, 0);
        assertTrue(now.getBoolean("away"));
        assertEquals("paused", now.getString("state"));
        assertTrue(now.isNull("need"));
        phone.play(stream("1"), false, false);
        assertFalse(phone.state(0, 0).getBoolean("away"));
    }

    @Test
    public void anotherDeviceCannotPoseAsTheTv() throws Exception {
        paired();
        List<String> seen = new CopyOnWriteArrayList<>();
        try (HttpServer impostor = new HttpServer(new InetSocketAddress("127.0.0.1", 0), (request, reply) -> {
            seen.add(request.target + request.headers);
            reply.send(200, "application/json", "{\"app\":\"stream-cast\",\"id\":\"tv1\",\"paired\":true,\"proofs\":[\"x\"]}".getBytes(StandardCharsets.UTF_8));
        })) {
            assertFalse(new TvLink("127.0.0.1:" + impostor.port(), "the token").hello().getBoolean("paired"));
            assertFalse(seen.toString(), seen.toString().contains("the token"));
        }
    }

    @Test
    public void nestedJsonDoesNotEndTheApp() throws Exception {
        for (int size : new int[]{900, 400_000}) {
            HttpURLConnection c = (HttpURLConnection) new URL("http://" + address + "/pair").openConnection();
            c.setDoOutput(true);
            c.getOutputStream().write(("{\"a\":" + "[".repeat(size)).getBytes(StandardCharsets.US_ASCII));
            assertTrue(c.getResponseCode() >= 400);
        }
        assertEquals("tv1", new TvLink(address, null).hello().getString("id"));
    }

    @Test
    public void aWrongCode() throws Exception {
        TvLink phone = new TvLink(address, null);
        phone.startPairing();
        String wrong = code.equals("0000") ? "0001" : "0000";
        for (int i = 0; i < Pairing.TRIES; i++) assertEquals(403, status(() -> phone.pair(wrong)));
        assertNull(code);
        assertEquals(429, status(phone::startPairing));
    }

    @Test
    public void thePhoneHearsOfAChangeAtOnce() throws Exception {
        TvLink phone = paired();
        phone.play(stream("1"), false, false);
        JSONObject now = phone.state(0, 0);
        assertEquals("loading", now.getString("state"));
        new Thread(() -> {
            sleep(200);
            state.needLink(403, 7_000);
        }).start();
        long before = System.nanoTime();
        JSONObject need = phone.state(now.getLong("version"), 20).getJSONObject("need");
        assertTrue(System.nanoTime() - before < 5_000_000_000L);
        assertEquals(403, need.getInt("status"));
        assertEquals(7_000, need.getInt("playedMs"));
        phone.play(stream("1"), true, false);
        assertTrue(phone.state(0, 0).isNull("need"));
    }

    @Test
    public void aFreshLinkForAStreamThatWasStopped() throws Exception {
        TvLink phone = paired();
        phone.play(stream("1"), false, false);
        state.stopped();
        assertEquals(409, status(() -> phone.play(stream("1"), true, false)));
        phone.play(stream("2"), false, false);
        assertEquals(409, status(() -> phone.play(stream("1"), true, false)));
        assertEquals(2, calls.size());
    }

    @Test
    public void pagesInABrowserAreRefused() throws Exception {
        for (String[] header : new String[][]{{"Origin", "http://a.example"}, {"Host", "tv.example"}, {"Host", "8.8.8.8"}}) {
            HttpURLConnection c = (HttpURLConnection) new URL("http://" + address + "/hello").openConnection();
            c.setRequestProperty(header[0], header[1]);
            assertEquals(header[1], 403, c.getResponseCode());
        }
    }

    @Test
    public void brokenRequests() throws Exception {
        for (String text : new String[]{"\r\n\r\n", "nonsense\r\n\r\n", "GET /hello\r\n\r\n", "POST /pair HTTP/1.1\r\nContent-Length: 99999999\r\n\r\n", "POST /pair HTTP/1.1\r\nContent-Length: -1\r\n\r\n",
                "POST /pair HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: 3\r\n\r\n{{{", "GET /" + "a".repeat(40_000) + " HTTP/1.1\r\n\r\n"}) {
            try (Socket socket = new Socket("127.0.0.1", server.port())) {
                OutputStream out = socket.getOutputStream();
                out.write(text.getBytes(StandardCharsets.US_ASCII));
                out.flush();
                String answer;
                try {
                    answer = TvLink.read(socket.getInputStream(), 10_000);
                } catch (java.net.SocketException e) {
                    continue;          // hung up on: fine as well
                }
                assertTrue(answer, answer.isEmpty() || answer.startsWith("HTTP/1.1 400"));
            }
        }
        assertEquals("tv1", new TvLink(address, null).hello().getString("id"));
    }

    @Test
    public void thePhoneStaysAtHome() {
        assertThrows(java.io.IOException.class, () -> new TvLink("8.8.8.8:80", "t").hello());
        assertThrows(java.io.IOException.class, () -> new TvLink("tv.example:80", "t").hello());
    }

    @Test
    public void ownAddress() throws Exception {
        assertEquals(InetAddress.getByName("127.0.0.1"), new TvLink(address, null).ownAddress());
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }
}
