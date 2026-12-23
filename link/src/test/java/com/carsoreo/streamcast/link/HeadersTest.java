package com.carsoreo.streamcast.link;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

public class HeadersTest {

    private static final Map<String, String> SENT = Map.of("Referer", "https://page.example/", "User-Agent", "Phone", "Accept", "*/*", "Range", "bytes=0-",
            "Authorization", "Bearer x", "X-Requested-With", "app", "X-Seat", "7", "sec-ch-ua", "x", "Accept-Encoding", "br");

    @Test
    public void whatGoesEverywhere() {
        assertEquals(Map.of("Referer", "https://page.example/", "User-Agent", "Phone", "Origin", "https://page.example"),
                HeaderChoice.everywhere(SENT, "https://cdn.example/a.m3u8", true));
        // A video tag sends no Origin, and neither does a request to the page's own host.
        assertFalse(HeaderChoice.everywhere(SENT, "https://cdn.example/a.mp4", false).containsKey("Origin"));
        assertFalse(HeaderChoice.everywhere(SENT, "https://page.example/a.m3u8", true).containsKey("Origin"));
    }

    @Test
    public void anOriginThatWasSentStays() {
        assertEquals("null", HeaderChoice.everywhere(Map.of("origin", "null", "Referer", "https://page.example/"), "https://cdn.example/a.m3u8", true).get("Origin"));
    }

    @Test
    public void whatGoesToOneHostOnly() {
        assertEquals(Map.of("Authorization", "Bearer x", "X-Seat", "7", "Cookie", "a=b"), HeaderChoice.onlyThere(SENT, "a=b", "app"));
        assertEquals("XMLHttpRequest", HeaderChoice.onlyThere(Map.of("X-Requested-With", "XMLHttpRequest"), null, "app").get("X-Requested-With"));
        assertEquals(Map.of(), HeaderChoice.onlyThere(Map.of("X-A", "1\r\nX-B: 2", "Bad name", "1"), "a=b\n", "app"));
    }

    private static Stream stream() {
        return new Stream("1", "https://cdn.example:8443/a.m3u8?t=secret", Media.Kind.HLS, "Title", Map.of("Referer", "https://page.example/"),
                Map.of("https://cdn.example", Map.of("Cookie", "seat=1")));
    }

    @Test
    public void cookiesGoToTheirHostAndNoOther() {
        assertEquals("seat=1", stream().headersFor("https://cdn.example/1.ts").get("Cookie"));
        for (String other : new String[]{"https://other.example/1.ts", "http://cdn.example/1.ts", "https://cdn.example.evil/1.ts"}) {
            assertEquals(other, Map.of("Referer", "https://page.example/"), stream().headersFor(other));
        }
    }

    @Test
    public void thereAndBack() {
        Stream back = Stream.parse(new JSONObject(stream().toJson().toString()));
        assertEquals(stream().url, back.url);
        assertEquals(stream().kind, back.kind);
        assertEquals(stream().headers, back.headers);
        assertEquals(stream().hosts, back.hosts);
    }

    @Test
    public void whatTheTvDoesNotTake() {
        for (String[] change : new String[][]{{"url", "file:///sdcard/a.mp4"}, {"url", "content://a/b"}, {"kind", "KEY"}, {"kind", "x"}, {"id", "a b"}, {"id", ""}}) {
            JSONObject json = stream().toJson().put(change[0], change[1]);
            assertThrows(change[1], JSONException.class, () -> Stream.parse(json));
        }
        JSONObject json = stream().toJson().put("headers", new JSONObject().put("Referer", "a\r\nCookie: b"));
        assertThrows(JSONException.class, () -> Stream.parse(json));
    }

    @Test
    public void nothingSecretInALog() {
        assertEquals("HLS from cdn.example", stream().toString());
    }

    @Test
    public void cookiesThatComeLater() {
        Cookies cookies = new Cookies();
        assertEquals("a=1; b=x=y", cookies.header("https://cdn.example/v/1.ts", "a=1; b=x=y"));
        cookies.received("https://cdn.example/v/list.m3u8", Map.of("Set-Cookie", java.util.List.of("a=2; Path=/v; Max-Age=60", "c=3; Path=/other")));
        assertEquals("a=2; b=x=y", cookies.header("https://cdn.example/v/1.ts", "a=1; b=x=y"));
        assertEquals("a=1", cookies.header("https://other.example/v/1.ts", "a=1"));
    }
}
