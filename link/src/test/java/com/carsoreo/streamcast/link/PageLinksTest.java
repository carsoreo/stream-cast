package com.carsoreo.streamcast.link;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.List;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PageLinksTest {

    private static final String PAGE = "https://hub.example/today";

    private final JSONArray links = new JSONArray();

    private PageLinksTest link(String url, String name, boolean menu) {
        links.put(new JSONObject().put("url", url).put("name", name).put("menu", menu));
        return this;
    }

    private PageLinksTest link(String url, String name) {
        return link(url, name, false);
    }

    private List<PageLinks.Link> all() {
        return PageLinks.of(PAGE, new JSONObject().put("page", PAGE).put("links", links).toString(), url -> url.contains("ads.example")).links;
    }

    private String urls() {
        return all().stream().map(l -> l.url.replace("https://hub.example", "")).collect(Collectors.joining(" "));
    }

    @Test
    public void keepsTheOrderAndEachPageOnce() {
        link("https://hub.example/b", "").link("https://hub.example/a", "A").link("https://hub.example/b#comments", " The \n B ");
        assertEquals("/b /a", urls());
        assertEquals("The B", all().get(0).name);
    }

    @Test
    public void leavesOutWhatIsNothingToWatch() {
        link(PAGE + "#top", "Up").link("https://hub.example/", "Start").link("https://hub.example/login", "Log in").link("https://hub.example/DMCA.html", "DMCA")
                .link("https://www.facebook.com/hub", "Facebook").link("https://t.me/hub", "Telegram").link("https://hub.example/poster.jpg", "Poster")
                .link("javascript:void(0)", "Script").link("mailto:a@hub.example", "Mail")
                .link("https://hub.example/first-contact", "First Contact").link("https://other.example/", "Another site").link("https://hub.example/#/watch/1", "In a script's page")
                .link("https://hub.example/?id=4", "By number").link("https://notfacebook.com/x", "Not Facebook").link("https://ads.example/go", "Win");
        assertEquals("/first-contact https://other.example/ /#/watch/1 /?id=4 https://notfacebook.com/x", urls());
    }

    private String under(String... headings) {
        links.clear();
        links.put(new JSONObject().put("url", "https://hub.example/a").put("name", "North - South").put("headings", new JSONArray(List.of(headings))));
        PageLinks.Link link = all().get(0);
        return link.heading + " < " + link.over;
    }

    @Test
    public void theHeadings() {
        assertEquals(" < ", under());
        assertEquals("Premier League < Football · Women's sport", under("Premier League", "Football", "Women's sport", "More to see"));
        assertEquals("Football < Women", under("Football", "Women"));
        assertEquals("the day is no topic", "Football < ", under("Friday", "Football"));
        assertEquals("only what surely is one", "Friday < ", under("Friday", "Latest news"));
        assertEquals("Films < ", under("Films", "More to see"));
    }

    @Test
    public void whenItBegins() {
        links.put(new JSONObject().put("url", "https://hub.example/a").put("name", "North - South").put("starts", 1_766_610_000_000L)).put(new JSONObject().put("url", "https://hub.example/b").put("starts", "soon"));
        link("https://hub.example/c", "C");
        assertEquals("[1766610000000, 0, 0]", all().stream().map(l -> l.starts).collect(Collectors.toList()).toString());
    }

    @Test
    public void nothingAtHomeAndNothingThatActs() {
        for (String url : new String[]{"http://192.168.0.1/reboot", "http://10.0.0.5:8080/", "http://127.0.0.1/x", "http://[::1]/x", "http://router/x", "http://nas.local/x", "http://box.home.arpa/x", "http://0.0.0.0/x",
                "https://hub.example/?action=logout", "https://hub.example/list?id=3&do=delete&x=1", "https://hub.example/delete/5"}) link(url, "Watch");
        link("https://hub.example/?q=delete-me-not", "A").link("https://10.example.com/", "B").link("https://local.example/x", "C");
        assertEquals("/?q=delete-me-not https://10.example.com/ https://local.example/x", urls());
        String home = "http://192.168.0.5/";
        String answer = new JSONObject().put("page", home).put("links", new JSONArray().put(new JSONObject().put("url", "http://192.168.0.6/x"))).toString();
        assertEquals("from home to home", 1, PageLinks.of(home, answer, url -> false).links.size());
    }

    @Test
    public void menusOnlyCountWhenThePageHasNearlyNothingElse() {
        link("https://hub.example/m", "Menu", true).link("https://hub.example/1", "1").link("https://hub.example/2", "2");
        assertEquals("/1 /2 /m", urls());
        link("https://hub.example/3", "3");
        assertEquals("/1 /2 /3", urls());
    }

    @Test
    public void aLinkWithoutWordsIsNamedAfterItsAddress() {
        link("https://hub.example/watch/Channel-One.html?x=1", " ").link("https://hub.example/?id=4", "");
        assertEquals("channel one", all().get(0).name);
        assertEquals("hub.example", all().get(1).name);
    }

    @Test
    public void anAnswerFromThePageBeforeOrNoneAtAllCountsForNothing() {
        link("https://hub.example/1", "1");
        assertTrue(PageLinks.of("https://hub.example/other", new JSONObject().put("page", PAGE).put("links", links).toString(), url -> false).links.isEmpty());
        for (String odd : new String[]{"null", "", "[]", "{}", "{\"page\":\"" + PAGE + "\",\"links\":[1,null,{}]}"}) assertTrue(odd, PageLinks.of(PAGE, odd, url -> false).links.isEmpty());
    }

    @Test
    public void aHugePageIsCutOff() {
        for (int i = 0; i < 500; i++) link("https://hub.example/" + i, "x".repeat(400));
        assertEquals(200, all().size());
        assertEquals(121, all().get(0).name.length());
    }

    @Test
    public void advertisingHosts() {
        AdHosts ads = new AdHosts("# list\nads.example\r\n0.0.0.0 Banner.example # two\n\n127.0.0.1 localhost\n0.0.0.0\n");
        for (String host : new String[]{"ads.example", "a.b.ads.example", "banner.example"}) assertTrue(host, ads.has(host));
        for (String host : new String[]{"loads.example", "example", "", "localhost", "0.0.0.0", "ads.example.org"}) assertFalse(host, ads.has(host));
    }

    @Test
    public void savedPages() {
        Saved saved = Saved.parse(null).with(PAGE, "Today").with(PAGE + "#top", "Again").with("https://b.example/", "").with("about:blank", "Blank");
        assertEquals(2, saved.pages.size());
        assertTrue(saved.has(PAGE + "#top"));
        Saved read = Saved.parse(saved.renamed(PAGE, "Hub \"1\"").toJson());
        assertEquals("Hub \"1\"", read.pages.get(0).name);
        assertEquals("b.example", read.pages.get(1).name);
        assertFalse(read.without(PAGE).has(PAGE));
        assertTrue(Saved.parse("{broken").pages.isEmpty());
    }

    @Test
    public void whatWorkedBeforeIsKept() {
        Saved saved = Saved.parse("[{\"url\":\"" + PAGE + "\",\"name\":\"From version 0.2\"}]");
        assertTrue(saved.worked(PAGE).isEmpty());
        saved = saved.worked(PAGE, java.util.List.of("https://b.example/1", "https://b.example/2")).worked(PAGE + "#top", java.util.List.of("https://b.example/3", "https://b.example/1"));
        Saved read = Saved.parse(saved.renamed(PAGE, "Hub").toJson());
        assertEquals("[https://b.example/3, https://b.example/1, https://b.example/2]", read.worked(PAGE).toString());
        java.util.List<String> many = new java.util.ArrayList<>();
        for (int i = 0; i < 100; i++) many.add("https://b.example/n" + i);
        assertEquals(60, read.worked(PAGE, many).worked(PAGE).size());
        assertTrue("not saved", read.worked("https://c.example/").isEmpty());
    }
}
