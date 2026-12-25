package com.carsoreo.streamcast.link;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** What a look at a stream shows, and how little it asks for. */
public class StreamProbeTest {

    private HttpServer server;
    private String site;
    private boolean noParts;
    private final Map<String, String> files = new java.util.HashMap<>();
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());

    @Before
    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::answer);
        server.start();
        site = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
        files.put("list.m3u8", "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=640x360\nlow.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=2,RESOLUTION=1920x1080\nlow.m3u8\n");
        files.put("low.m3u8", "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6.0,\n1.ts\n#EXTINF:4.5,\n2.ts\n#EXT-X-ENDLIST\n");
        files.put("1.ts", "G".repeat(5_000));
    }

    @After
    public void stop() {
        server.stop(0);
    }

    private void answer(HttpExchange exchange) throws IOException {
        String name = exchange.getRequestURI().getPath().substring(1), range = exchange.getRequestHeaders().getFirst("Range");
        asked.add(name + (range == null ? "" : " " + range));
        String text = files.get(name);
        int status = text == null ? 404 : range == null ? 200 : noParts ? 416 : 206;
        byte[] body = status >= 400 ? new byte[0] : text.substring(0, status == 206 ? Math.min(2_048, text.length()) : text.length()).getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private StreamProbe.Facts look(String name, Media.Kind kind) {
        return StreamProbe.look(new Stream("1", site + name, kind, "", Map.of(), Map.of()), site, () -> false);
    }

    @Test
    public void aFilmWithItsHeightAndLength() {
        StreamProbe.Facts facts = look("list.m3u8", Media.Kind.HLS);
        assertNull(facts.problem);
        assertEquals("false 1080 10500", facts.live + " " + facts.height + " " + facts.ms);
        assertTrue("only the beginning of the picture: " + asked, asked.contains("1.ts bytes=0-2047"));
        assertEquals(3, asked.size());
    }

    @Test
    public void aServerThatKnowsNoParts() {
        noParts = true;
        assertNull(look("list.m3u8", Media.Kind.HLS).problem);
        assertTrue(asked.contains("1.ts"));
        files.remove("1.ts");
        assertEquals("status 404", look("list.m3u8", Media.Kind.HLS).problem);
    }

    @Test(timeout = 8_000)
    public void aServerThatNeverComesToAnEnd() {
        server.createContext("/slow", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            for (int i = 0; i < 100; i++) {
                exchange.getResponseBody().write('#');
                exchange.getResponseBody().flush();
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    break;
                }
            }
        });
        long until = System.nanoTime() + 1_000_000_000L;
        assertEquals("IOException", StreamProbe.look(new Stream("1", site + "slow", Media.Kind.HLS, "", Map.of(), Map.of()), site, () -> System.nanoTime() > until).problem);
    }

    @Test
    public void dash() {
        files.put("a.mpd", "<MPD type=\"static\" mediaPresentationDuration=\"PT1H2M3.5S\"><Representation height=\"720\"/><Representation height=\"1080\"/></MPD>");
        StreamProbe.Facts film = look("a.mpd", Media.Kind.DASH);
        assertEquals("null false 1080 3723500", film.problem + " " + film.live + " " + film.height + " " + film.ms);
        files.put("b.mpd", "<MPD type=\"dynamic\"></MPD>");
        assertTrue(look("b.mpd", Media.Kind.DASH).live);
        files.put("c.mpd", "<MPD><ContentProtection/></MPD>");
        assertEquals("protected", look("c.mpd", Media.Kind.DASH).problem);
    }
}
