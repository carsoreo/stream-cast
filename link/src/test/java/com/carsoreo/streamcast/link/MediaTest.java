package com.carsoreo.streamcast.link;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class MediaTest {

    @Test
    public void byAddress() {
        assertEquals(Media.Kind.HLS, Media.byUrl("https://a.example/live/index.M3U8?token=x.mp4"));
        assertEquals(Media.Kind.DASH, Media.byUrl("https://a.example/v/manifest.mpd#t=10"));
        assertEquals(Media.Kind.FILE, Media.byUrl("http://a.example/film.mp4"));
        assertEquals(Media.Kind.SEGMENT, Media.byUrl("https://a.example/1.ts"));
        assertEquals(Media.Kind.SEGMENT, Media.byUrl("https://a.example/1.m4s"));
        assertEquals(Media.Kind.KEY, Media.byUrl("https://a.example/enc.key"));
    }

    @Test
    public void whatIsNoStream() {
        for (String url : new String[]{null, "", "blob:https://a.example/1.m3u8", "data:video/mp4;base64,AA", "https://a.example", "https://a.example/",
                "https://a.example/pixel.gif?u=https://b.example/live.m3u8", "https://a.example/watch?v=1.mp4", "https://a.mp4/"}) {
            assertEquals(url, Media.Kind.NONE, Media.byUrl(url));
        }
    }

    @Test
    public void byContentType() {
        assertEquals(Media.Kind.HLS, Media.byType("application/vnd.apple.mpegURL; charset=utf-8"));
        assertEquals(Media.Kind.HLS, Media.byType("audio/x-mpegurl"));
        assertEquals(Media.Kind.DASH, Media.byType("application/dash+xml"));
        assertEquals(Media.Kind.FILE, Media.byType("video/mp4"));
        assertEquals(Media.Kind.SEGMENT, Media.byType("video/MP2T"));
        assertEquals(Media.Kind.NONE, Media.byType("text/html"));
        assertEquals(Media.Kind.NONE, Media.byType(null));
    }
}
