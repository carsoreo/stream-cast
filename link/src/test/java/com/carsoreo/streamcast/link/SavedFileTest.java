package com.carsoreo.streamcast.link;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SavedFileTest {

    private static Saved saved(String... urls) {
        Saved saved = Saved.parse(null);
        for (String url : urls) saved = saved.with(url, "Page " + (saved.pages.size() + 1));
        return saved;
    }

    private static Marks marks(String... favourites) {
        Marks marks = OnNow.parse(null, 0).marks;
        marks.addFavourites(List.of(favourites));
        marks.add("Lakers");
        return marks;
    }

    @Test
    public void whatGoesOutComesBack() {
        Saved saved = saved("https://a.example/", "https://b.example/live/football?day=today&page=2#list").worked("https://a.example/", List.of("https://a.example/play/1?token=abc"));
        SavedFile file = SavedFile.of(saved, marks("north / south # football", "channel 5 @ a.example # "));
        assertFalse("nothing but the pages themselves", file.toJson().contains("play"));
        SavedFile read = SavedFile.parse(file.toJson());
        assertEquals(file.toJson(), read.toJson());
        assertEquals(List.of("north / south # football", "channel 5 @ a.example # "), read.favourites);
        Marks marks = marks();
        marks.remove("lakers");
        read.into(marks);
        assertEquals(List.of("Lakers"), marks.words());
        assertEquals(2, marks.favourites().size());
        Saved there = read.into(Saved.parse(null).with("https://a.example/", "My name for it"));
        assertEquals("My name for it", there.pages.get(0).name);
        assertEquals("https://b.example/live/football?day=today&page=2#list", there.pages.get(1).url);
        assertEquals("nothing twice", 2, read.into(there).pages.size());
        assertTrue(file.leftOut.isEmpty() && file.shortened.isEmpty());
    }

    @Test
    public void nothingOfTheHomeNetwork() {
        for (String url : new String[]{"http://192.168.1.20:8080/", "http://10.0.0.1/", "http://nas/", "http://nas.local/films", "http://localhost/", "http://[fe80::1]/", "http://3232235777/", "http://192.168.257/", "http://192.168.1.1./",
                "http://192-168-1-20.names.example/", "http://10.0.0.5.names.example/", "https://a.example/through/192.168.1.20/"}) {
            assertNull(url, PublicAddress.of(url));
            SavedFile file = SavedFile.of(saved(url), marks());
            assertEquals(url, 0, file.pages.size());
            assertEquals(url, List.of("Page 1"), file.leftOut);
        }
        assertEquals("https://a.example/?b=1", PublicAddress.of("https://a.example/?from=http%3A%2F%2Fnas.local%2F&b=1&at=http%253A%252F%252F192.168.1.20%252F"));
        assertEquals("https://8.8.4.4/", PublicAddress.of("https://8.8.4.4/"));
        SavedFile file = SavedFile.of(Saved.parse(null).with("https://a.example/", "Mine 192.168.1.20"), marks("channel 5 @ 192.168.1.20 # ", "channel 5 @ nas # tv", "channel 5 @ a.example # "));
        assertEquals("a.example", file.pages.get("https://a.example/"));
        assertEquals(List.of("channel 5 @ a.example # "), file.favourites);
    }

    /** What a browser makes an address at home of, though it does not look like one. */
    @Test
    public void norInAnotherWayToWriteIt() {
        for (String url : new String[]{"http://192.168.0.%31/", "http://192.168.0.\uff11/", "http://192.168.0\u30021/", "http://nas.loc%61l/", "http://nas.loc\u00adal/", "http://192.168.0.1\u200b/"}) assertNull(url, PublicAddress.of(url));
        for (String url : new String[]{"https://m\u00fcnchen.example/", "https://xn--mnchen-3ya.example/", "https://a_b.example/"}) assertEquals(url, PublicAddress.of(url));
    }

    @Test
    public void norOneFurtherIn() {
        for (String url : new String[]{"https://a.example/go?day=1&next=%2Flive%3Ftoken%3Dabc", "https://a.example/go?day=1&next=https%3A%2F%2Fme%3Aword%40b.example%2F", "https://a.example/go?day=1&page=2;token=abc"}) {
            assertEquals(url, "https://a.example/go?day=1", PublicAddress.of(url));
        }
        for (String url : new String[]{"https://a.example/token=abc/live", "https://a.example/through/https://me:word@b.example/"}) assertNull(url, PublicAddress.of(url));
        for (String url : new String[]{"https://a.example/@channel/live", "https://a.example/go?next=%2Flive%3Fday%3D1", "https://a.example/page=2/"}) assertEquals(url, PublicAddress.of(url));
    }

    @Test
    public void nobodysKey() {
        for (Map.Entry<String, String> one : Map.of(
                "https://name:word@a.example/live", "https://a.example/live",
                "https://a.example/live?token=abc&day=1", "https://a.example/live?day=1",
                "https://a.example/live?PHPSESSID=1&auth_key=2&api.key=3&e-mail=4", "https://a.example/live",
                "https://a.example/live?x=9f86d081884c7d659a2feaa0c55ad015", "https://a.example/live",
                "https://a.example/live?x=eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmN", "https://a.example/live",
                "https://a.example/live;jsessionid=12?a=1", "https://a.example/live?a=1",
                "https://a.example/#access_token=1", "https://a.example/",
                "https://a.example/?author=smith&keyboard=1&v=dQw4w9WgXcQ", "https://a.example/?author=smith&keyboard=1&v=dQw4w9WgXcQ").entrySet()) assertEquals(one.getValue(), PublicAddress.of(one.getKey()));
        for (String url : new String[]{"https://a.example/s/9f86d081884c7d659a2feaa0c55ad015/", "https://a.example/u/123e4567-e89b-12d3-a456-426614174000", "https://a.example/Xk29fLq8Zr1Tb7Yw", "https://a.example/a b", "https://a.example\\@b.example/",
                "ftp://a.example/", "", null}) assertNull(url, PublicAddress.of(url));
        SavedFile file = SavedFile.of(saved("https://a.example/s/Xk29fLq8Zr1Tb7Yw", "https://a.example/?token=1"), marks());
        assertEquals(List.of("Page 1"), file.leftOut);
        assertEquals(List.of("Page 2"), file.shortened);
    }

    @Test
    public void wordsAreNoKeys() {
        for (String path : new String[]{"/premierleaguehighlights", "/LiveStreamFootballToday", "/northtown-southport-live-stream-2025-12-25", "/series/S01E05/", "/premierleague2025live", "/20251225193000", "/%D0%A4%D1%83%D1%82%D0%B1%D0%BE%D0%BB",
                "/channel/one-two-three.html", "/100%/", "/nba_streams_2025"}) assertEquals("https://a.example" + path, PublicAddress.of("https://a.example" + path));
    }

    @Test
    public void aFileMayComeFromAnybody() {
        for (String odd : new String[]{"", "{", "[]", "null", "{}", "{\"app\": \"Another\", \"pages\": []}"}) assertNull(odd, SavedFile.parse(odd));
        SavedFile file = SavedFile.parse("{\"app\": \"Stream Cast\", \"format\": 9, \"more\": 1, \"pages\": [1, {}, {\"url\": \"javascript:alert(1)\"}, {\"url\": \"http://192.168.1.1/reboot\"}, {\"url\": \"https://a.example/\"}], \"favorites\": [\"\", {}, \"a / b # \"]}");
        assertEquals(Set.of("https://a.example/"), file.pages.keySet());
        assertEquals("a.example", file.pages.get("https://a.example/"));
        assertTrue(file.favourites.contains("a / b # "));
        file = SavedFile.parse("{\"app\": \"Stream Cast\", \"pages\": [{\"url\": \"https://a.example/\", \"name\": \"\\u202emoc.elpmaxe\\nSecond\\u2066\"}, {\"url\": \"https://b.example/" + "a/".repeat(5_000)
                + "\"}], \"words\": [\"!!!\", \"\\u202eRiver\", \"" + "long ".repeat(20) + "\"]}");
        assertEquals("one line, in the order in which it is written", Map.of("https://a.example/", "moc.elpmaxe Second"), file.pages);
        assertEquals("only what can be a word in the list", 1, file.words.size());
        Marks marks = OnNow.parse(null, 0).marks;
        file.into(marks);
        assertEquals(List.of("River"), marks.words());
        StringBuilder many = new StringBuilder("{\"app\": \"Stream Cast\", \"pages\": [");
        for (int i = 0; i < 2_000; i++) many.append("{\"url\": \"https://a.example/").append(i).append("\"},");
        assertEquals(500, SavedFile.parse(many + "]}").pages.size());
    }
}
