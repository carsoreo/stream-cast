package com.carsoreo.streamcast.link;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlaylistTest {

    private static final String BASE = "https://a.example/live/list.m3u8?t=1";

    private static String hls(String text) {
        return Playlist.rewriteHls(text, BASE, url -> "[" + url + "]");
    }

    @Test
    public void segmentsAndQualities() {
        assertEquals("#EXTM3U\n#EXTINF:2.0,Part, URI=\n[https://a.example/live/1.ts]\n\n[https://b.example/2.ts?x=$1]\n",
                hls("#EXTM3U\r\n#EXTINF:2.0,Part, URI=\r\n1.ts\r\n\r\nhttps://b.example/2.ts?x=$1\r\n"));
        assertEquals("#EXT-X-STREAM-INF:BANDWIDTH=1\n[https://a.example/hi.m3u8]\n", hls("#EXT-X-STREAM-INF:BANDWIDTH=1\n/hi.m3u8"));
    }

    @Test
    public void aByteOrderMark() {
        assertEquals("#EXTM3U\n", hls("\uFEFF#EXTM3U"));
    }

    @Test
    public void addressesInTags() {
        assertEquals("#EXT-X-KEY:METHOD=AES-128,URI=\"[https://a.example/live/k?a,b]\",IV=0x1\n", hls("#EXT-X-KEY:METHOD=AES-128,URI=\"k?a,b\",IV=0x1"));
        assertEquals("#EXT-X-MAP:URI=\"[https://a.example/live/init.mp4]\"\n", hls("#EXT-X-MAP:URI=\"init.mp4\""));
        assertEquals("#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",URI=\"[https://b.example/a.m3u8]\"\n", hls("#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",URI=\"https://b.example/a.m3u8\""));
    }

    @Test
    public void whatStays() {
        for (String line : new String[]{"#EXT-X-KEY:METHOD=NONE", "#EXT-X-SESSION-KEY:METHOD=SAMPLE-AES,URI=\"skd://x\"", "#EXT-X-KEY:METHOD=AES-128,URI=\"data:;base64,AA==\"", "# a remark"}) {
            assertEquals(line + "\n", hls(line));
        }
    }

    @Test
    public void dash() {
        String mpd = "<MPD xmlns=\"urn:x\"><Location>https://a.example/m.mpd</Location><BaseURL serviceLocation=\"1\">https://b.example/v/?a=1&amp;b=2</BaseURL><BaseURL>sub/</BaseURL>"
                + "<SegmentTemplate media=\"/s/$RepresentationID$/$Number%05d$.m4s\" initialization=\"init.m4s\"/></MPD>";
        assertEquals("<MPD xmlns=\"urn:x\"><Location>[https://a.example/m.mpd]</Location><BaseURL serviceLocation=\"1\">[https://b.example/v/?a=1&amp;b=2]</BaseURL><BaseURL>sub/</BaseURL>"
                        + "<SegmentTemplate media=\"[https://a.example/s/$RepresentationID$/$Number%05d$.m4s]\" initialization=\"init.m4s\"/></MPD>",
                Playlist.rewriteDash(mpd, "https://a.example/live/m.mpd", url -> "[" + url + "]"));
    }

    @Test
    public void whatIsAPlaylist() {
        assertTrue(Playlist.isHls("\uFEFF#EXTM3U\n"));
        assertFalse(Playlist.isHls("<html>#EXTM3U"));
        assertTrue(Playlist.isMaster("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\na"));
        assertFalse(Playlist.isMaster("#EXTM3U\n#EXTINF:2,\na"));
    }
}
