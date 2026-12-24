package com.carsoreo.streamcast.link;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class UrlsTest {

    @Test
    public void parts() {
        assertEquals("https://a.example", Urls.origin("HTTPS://A.example:443/x"));
        assertEquals("http://a.example:8081", Urls.origin("http://a.example:8081?x"));
        assertEquals("", Urls.origin("nothing"));
        assertEquals("/a b/c.m3u8?x=/y", Urls.pathAndQuery("https://a.example/a b/c.m3u8?x=/y#z"));
        assertEquals("/?x", Urls.pathAndQuery("https://a.example?x"));
        assertEquals("/", Urls.pathAndQuery("https://a.example"));
        assertEquals("c.m3u8", Urls.name("https://a.example/b/c.m3u8?x=/y"));
    }

    @Test
    public void linksInAPlaylist() {
        String base = "https://a.example/b/list.m3u8?token=1/2";
        assertEquals("https://a.example/b/1.ts", Urls.resolve(base, "1.ts"));
        assertEquals("https://a.example/1.ts", Urls.resolve(base, "/1.ts"));
        assertEquals("https://c.example/1.ts", Urls.resolve(base, "//c.example/1.ts"));
        assertEquals("https://a.example/1.ts", Urls.resolve(base, "../1.ts"));
        assertEquals("https://a.example/b/list.m3u8?n=2", Urls.resolve(base, "?n=2"));
        assertEquals("https://a.example/b/a|b {c}.ts", Urls.resolve(base, "a|b {c}.ts"));
        assertNull(Urls.resolve(base, "skd://key"));
    }

    @Test
    public void onlyTheWeb() {
        assertTrue(Urls.isWeb("HTTP://a"));
        for (String url : new String[]{"file:///etc/hosts", "ftp://a/b", "http://", "http:///x", "javascript:1", ""}) assertFalse(url, Urls.isWeb(url));
    }

    @Test
    public void aLogNamesOnlyTheHost() {
        assertEquals("a.example", Urls.forLog("https://user:pass@a.example/secret/x.m3u8?token=1"));
        assertEquals("(no address)", Urls.forLog(null));
    }

    @Test
    public void oneSite() {
        assertTrue(Urls.sameSite("a.example.com", "example.com"));
        assertTrue(Urls.sameSite("10.0.0.1", "10.0.0.1"));
        assertFalse(Urls.sameSite("10.0.0.1", "11.0.0.1"));
        assertFalse(Urls.sameSite("a.co.uk", "b.co.uk"));
        assertTrue(Urls.sameSite("x.a.co.uk", "a.co.uk"));
        assertTrue(Urls.sameSite("www.nos.nl", "cdn.nos.nl"));
        assertFalse(Urls.sameSite("bank.com", "cdn.com"));
        assertFalse(Urls.sameSite("", ""));
    }
}
