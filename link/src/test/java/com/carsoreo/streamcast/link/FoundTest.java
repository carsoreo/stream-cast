package com.carsoreo.streamcast.link;

import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class FoundTest {

    private static final Map<String, String> SENT = Map.of("Referer", "https://page.example/", "User-Agent", "Phone");
    private final Found found = new Found("app");

    @Test
    public void onlyStreamsAreOffered() {
        assertNull(found.request("https://page.example/", SENT, null, 0));
        assertNull(found.request("https://cdn.example/1.ts", SENT, null, 0));
        assertNotNull(found.request("https://cdn.example/a.m3u8", SENT, null, 0));
        assertEquals(1, found.all().size());
        found.newPage();
        assertEquals(0, found.all().size());
    }

    @Test
    public void theListOfQualitiesComesFirst() {
        found.request("https://ads.example/spot.mp4", SENT, null, 0);
        found.request("https://cdn.example/master.m3u8", SENT, null, 1);
        found.request("https://cdn.example/720/list.m3u8", SENT, null, 2);
        assertEquals("https://cdn.example/master.m3u8", found.all().get(0).url);
        found.answer("https://cdn.example/720/list.m3u8", null, "media");
        found.request("https://cdn.example/other.m3u8", SENT, null, 3);
        found.answer("https://cdn.example/other.m3u8", null, "master");
        assertEquals("https://cdn.example/other.m3u8", found.all().get(0).url);
        assertEquals("https://ads.example/spot.mp4", found.all().get(3).url);
    }

    @Test
    public void partsOfAStreamAreNotListed() {
        found.request("https://cdn.example/watch", SENT, null, 0);
        found.answer("https://cdn.example/watch", "application/x-mpegurl", "master");
        found.request("https://cdn.example/720/list.m3u8", SENT, null, 1);
        found.answer("https://cdn.example/720/list.m3u8", null, "media");
        found.request("https://cdn.example/720/init.mp4", SENT, null, 2);
        assertEquals(1, found.all().size());
        found.request("https://files.example/film.mp4", SENT, null, 3);
        found.request("https://cdn.example/clips/film.mp4", SENT, null, 3);
        assertEquals(2, found.all().size());
    }

    @Test
    public void aLivePlaylistReadAgainAndAgain() {
        for (int i = 0; i < 5; i++) {
            found.request("https://cdn.example/live/list.m3u8", SENT, null, i);
            found.answer("https://cdn.example/live/list.m3u8", null, "media");
            found.request("https://cdn.example/live/" + i + ".mp4", SENT, null, i);
        }
        assertEquals(1, found.all().size());
    }

    @Test
    public void aClipNextToALiveStreamIsAnotherStream() {
        found.request("https://cdn.example/live/master.m3u8", SENT, null, 0);
        found.answer("https://cdn.example/live/master.m3u8", null, "master");
        found.request("https://cdn.example/clips/film.mp4", SENT, null, 1);
        assertEquals(2, found.all().size());
    }

    @Test
    public void everythingAtOnePath() {
        found.request("https://cdn.example/proxy?u=master", SENT, null, 0);
        found.answer("https://cdn.example/proxy?u=master", null, "master");
        for (int i = 0; i < 50; i++) {
            found.request("https://cdn.example/proxy?u=720&n=" + i, SENT, null, 1);
            found.answer("https://cdn.example/proxy?u=720&n=" + i, null, "media");
        }
        assertEquals(1, found.all().size());
        assertEquals("https://cdn.example/proxy?u=master", found.all().get(0).url);
        found.request("https://cdn.example/proxy?u=master&t=2", SENT, null, 2);
        found.answer("https://cdn.example/proxy?u=master&t=2", null, "master");
        assertEquals(1, found.all().size());
        assertEquals("https://cdn.example/proxy?u=master&t=2", found.all().get(0).url);
    }

    @Test
    public void theAnswerMayComeAfterTheNextRequest() {
        found.request("https://cdn.example/index.m3u8?q=all", SENT, null, 0);
        found.request("https://cdn.example/index.m3u8?q=720", SENT, null, 1);
        found.answer("https://cdn.example/index.m3u8?q=all", null, "master");
        found.answer("https://cdn.example/index.m3u8?q=720", null, "media");
        assertEquals(1, found.all().size());
        assertEquals("https://cdn.example/index.m3u8?q=all", found.all().get(0).url);
    }

    @Test
    public void severalChannelsOnOnePage() {
        found.request("https://cdn.example/sports/t8/index.m3u8", SENT, null, 0);
        found.request("https://cdn.example/news/t9/index.m3u8", SENT, null, 0);
        assertEquals("https://cdn.example/news/t9/index.m3u8", Found.successor("https://cdn.example/news/t1/index.m3u8", Media.Kind.HLS, found.all()).url);
        assertEquals("https://cdn.example/sports/t8/index.m3u8", Found.successor("https://cdn.example/sports/t1/index.m3u8", Media.Kind.HLS, found.all()).url);
    }

    @Test
    public void aFilmInHundredsOfPiecesStaysOneStream() {
        found.request("https://cdn.example/film.mpd", SENT, null, 0);
        for (int i = 0; i < 100; i++) found.request("https://cdn.example/480/" + i + ".m4v", SENT, null, i);
        assertEquals(1, found.all().size());
        assertEquals("https://cdn.example/film.mpd", found.all().get(0).url);
        for (int i = 0; i < 100; i++) found.request("https://cdn.example/" + i + ".m3u8", SENT, null, i);
        assertEquals(30, found.all().size());
    }

    @Test
    public void aNewTokenTakesThePlaceOfTheOld() {
        found.request("https://cdn.example/a.m3u8?t=1", SENT, null, 10);
        found.request("https://cdn.example/a.m3u8?t=2", SENT, null, 20);
        assertEquals(1, found.all().size());
        assertEquals("https://cdn.example/a.m3u8?t=2", found.all().get(0).url);
        assertEquals(20, found.all().get(0).at);
    }

    @Test
    public void byContentTypeAndOnlyWhatWasReallyAskedFor() {
        found.request("https://cdn.example/watch", SENT, "seat=1", 0);
        assertNull("the page made this one up", found.answer("https://bank.example/a.m3u8", "application/x-mpegurl", "master"));
        assertNull(found.answer("https://cdn.example/watch", "text/html", ""));
        Found.Item item = found.answer("https://cdn.example/watch", "text/plain", "media");
        assertSame(Media.Kind.HLS, item.kind);
        Stream stream = found.stream(item, "1", "Title");
        assertEquals("https://page.example", stream.headers.get("Origin"));
        assertEquals("seat=1", stream.headersFor("https://cdn.example/1.ts").get("Cookie"));
    }

    @Test
    public void headersOfEveryHostInvolved() {
        found.request("https://api.example/me", Map.of("Authorization", "Bearer mail"), "session=1", 0);
        found.request("https://seg.example/1.ts", SENT, "edge=2", 0);
        Stream stream = found.stream(found.request("https://cdn.example/a.m3u8", SENT, "seat=1", 0), "1", "");
        assertEquals("edge=2", stream.headersFor("https://seg.example/2.ts").get("Cookie"));
        assertFalse("not part of the stream", stream.hosts.containsKey("https://api.example"));
    }

    @Test
    public void whatTakesThePlaceOfALinkThatRanOut() {
        String old = "https://cdn1.example/live/t1/master.m3u8?e=1";
        found.request("https://ads.example/spot.mp4", SENT, null, 0);
        found.request("https://ads.example/ad.m3u8", SENT, null, 0);
        assertNull(Found.successor(old, Media.Kind.HLS, found.all()));
        found.request("https://cdn1.example/live/t2/720.m3u8", SENT, null, 0);
        found.request("https://cdn2.example/live/t2/master.m3u8", SENT, null, 0);
        assertEquals("https://cdn2.example/live/t2/master.m3u8", Found.successor(old, Media.Kind.HLS, found.all()).url);
        assertNull(Found.successor(old, Media.Kind.DASH, List.of()));
    }

    /** A video tag says what it will play before anybody presses play. */
    @Test
    public void namedByAVideoTag() {
        Found.Item item = found.named("https://cdn.example/live?id=1", "application/x-mpegURL", "https://page.example/watch#top", "Phone", "seat=1", 5);
        assertEquals(Media.Kind.HLS, item.kind);
        Stream stream = found.stream(item, "1", "");
        assertEquals("only the site, for another host", "https://page.example/", stream.headersFor(item.url).get("Referer"));
        assertEquals("Phone", stream.headersFor(item.url).get("User-Agent"));
        assertEquals("seat=1", stream.headersFor(item.url).get("Cookie"));
        assertNull("a video tag sends none", stream.headersFor(item.url).get("Origin"));
        assertNull("known already", found.named("https://cdn.example/live?id=1", "", "https://page.example/", "Phone", null, 6));

        Found.Item own = found.named("https://page.example/film.mp4", "", "https://page.example/watch#top", "Phone", null, 7);
        assertEquals("https://page.example/watch", found.stream(own, "2", "").headersFor(own.url).get("Referer"));
        assertNull(found.named("blob:https://page.example/1", "", "https://page.example/", "Phone", null, 8));
        assertNull(found.named("https://cdn.example/1.ts", "", "https://page.example/", "Phone", null, 9));
        found.request("https://cdn.example/live?id=1", SENT, null, 9);
        assertNull("the tag only knows that it is a video", found.answer("https://cdn.example/live?id=1", "video/unknown", ""));
        assertEquals("the list before the file", "https://cdn.example/live?id=1", found.all().get(0).url);
    }

    @Test
    public void whatThePageAsksForCountsMoreThanWhatItNames() {
        found.named("https://cdn.example/a.m3u8", "", "https://page.example/", "Phone", null, 0);
        found.request("https://cdn.example/a.m3u8?token=1", Map.of("Referer", "https://frame.example/", "User-Agent", "Phone"), null, 1);
        assertEquals(1, found.all().size());
        assertEquals("https://cdn.example/a.m3u8?token=1", found.all().get(0).url);
        assertEquals("https://frame.example/", found.stream(found.all().get(0), "1", "").headersFor("https://cdn.example/a.m3u8").get("Referer"));
    }
}
