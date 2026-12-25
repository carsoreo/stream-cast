package com.carsoreo.streamcast.phone;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.PageLinks;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LinkScanTest implements LinkScan.Listener {

    private static final String PAGE = "https://hub.example/start";
    private static final String SITE = "https://hub.example/";

    private final Map<String, LinkCheck.Done> open = new LinkedHashMap<>();
    private final Map<String, String> cameFrom = new LinkedHashMap<>();
    private final List<String> ready = new ArrayList<>();
    private int pages;
    private final LinkScan scan = new LinkScan(PAGE, List.of(), (url, from, done) -> {
        String name = url.substring(SITE.length());
        open.put(name, done);
        cameFrom.put(name, from.substring(SITE.length()));
        pages++;
        return () -> open.remove(name);
    }, this, 4, 150);

    @Override
    public void changed() {
    }

    @Override
    public void ready(LinkScan.Row top, LinkScan.Row stream) {
        ready.add(top.name + ">" + (stream == null ? "nothing" : stream.name));
    }

    private static PageLinks links(String... names) {
        try {
            JSONArray all = new JSONArray();
            for (String name : names) all.put(new JSONObject().put("url", SITE + name).put("name", name));
            return PageLinks.of(PAGE, new JSONObject().put("page", PAGE).put("links", all).toString(), url -> false);
        } catch (JSONException e) {
            throw new AssertionError(e);
        }
    }

    private static PageLinks numbers(int to) {
        String[] names = new String[to];
        for (int i = 0; i < to; i++) names[i] = "" + (i + 1);
        return links(names);
    }

    private void stream(String name) {
        LinkCheck.Done done = open.remove(name);
        done.trying();
        done.done(new Found("app"), new Found.Item(), false, null);
    }

    private void nothing(String name, String... further) {
        open.remove(name).done(null, null, false, links(further));
    }

    private void refused(String name) {
        open.remove(name).done(null, null, true, links());
    }

    private String list() {
        return scan.found.stream().map(row -> row.top().name + "=" + row.name).collect(Collectors.joining(" ")) + " | "
                + scan.without().stream().map(row -> row.name).collect(Collectors.joining(" "));
    }

    @Test
    public void fourAtATimeInTheOrderOfThePage() {
        scan.add(numbers(6));
        assertEquals("[1, 2, 3, 4]", open.keySet().toString());
        stream("2");
        assertEquals("[1, 3, 4, 5]", open.keySet().toString());
        scan.add(numbers(7));          // the page has brought more meanwhile
        assertEquals(7, scan.rows.size());
        for (String name : new String[]{"1", "3", "4", "5", "6", "7"}) nothing(name);
        assertFalse(scan.busy());
        assertEquals("2=2 | 1 3 4 5 6 7", list());
        assertEquals(7, scan.checked());
        assertTrue(ready.isEmpty());
    }

    @Test
    public void threeLayersAndNoFurther() {
        scan.add(links("a", "b"));
        nothing("a", "a1", "b");
        assertEquals("a layer only begins when the one before is done", "[b]", open.keySet().toString());
        stream("b");
        assertEquals("[a1]", open.keySet().toString());
        assertEquals("a", cameFrom.get("a1"));
        nothing("a1", "a2", "a3");
        stream("a2");
        nothing("a3", "a4");
        assertTrue(open.isEmpty());
        assertEquals("b=b a=a2 | ", list());
    }

    @Test
    public void severalStreamsBehindOneLink() {
        scan.add(links("a", "b"));
        nothing("a", "a1", "a2", "a3");
        nothing("b");
        stream("a2");
        stream("a1");
        nothing("a3");
        assertEquals("a=a2 a=a1 | b", list());
    }

    @Test
    public void whatIsOnEveryPageBelongsToNone() {
        scan.add(links("a", "b", "c", "d"));
        nothing("a", "news", "a1");
        nothing("b", "news", "b1", "shared");
        nothing("c", "news", "shared");
        nothing("d", "news");
        assertEquals("[a1, b1, shared]", open.keySet().toString());
    }

    @Test
    public void menusAndManyLinksDoNotExplode() {
        scan.add(numbers(50));
        for (int page = 0; !open.isEmpty(); page++) {
            String name = open.keySet().iterator().next();
            String[] further = new String[30];
            for (int i = 0; i < 30; i++) further[i] = i < 10 ? "menu" + i : name + "-" + i;
            nothing(name, further);
        }
        assertEquals(150, pages);
        assertFalse(scan.busy());
        assertTrue(cameFrom.keySet().stream().noneMatch(name -> name.startsWith("menu")));
    }

    @Test
    public void theNextOneStartsWhileAStreamIsBeingTried() {
        scan.add(numbers(6));
        open.get("2").trying();
        assertEquals("[1, 2, 3, 4, 5]", open.keySet().toString());
        nothing("2");
        assertEquals("[1, 3, 4, 5]", open.keySet().toString());
        assertEquals("a slot is not given away twice", 5, pages);
    }

    @Test
    public void aLinkBackToThePageIsNoLinkOfItsOwn() {
        scan.add(links("a"));
        nothing("a", "start", "a1");
        assertEquals("[a1]", open.keySet().toString());
    }

    @Test
    public void aTapNeverPlaysWhatMayBelongToTheWholeSite() {
        scan.add(numbers(9));
        scan.want(scan.rows.get(0));
        nothing("1", "channel");
        stream("channel");
        assertEquals("it is listed, but not played", "[]", ready.toString());
        assertEquals("1=channel | ", list());
        for (String name : new String[]{"2", "3"}) nothing(name);
        scan.want(scan.rows.get(3));
        nothing("4", "4a");
        stream("4a");
        assertEquals("[4>4a]", ready.toString());
    }

    @Test
    public void theOneThatWasTappedGoesFirstWithAllBehindItAndTheLastTapCounts() {
        scan.add(numbers(9));
        for (String name : new String[]{"1", "2", "3"}) nothing(name);
        for (String name : new String[]{"4", "5", "6", "7"}) assertTrue(name, open.containsKey(name));
        scan.want(scan.rows.get(7));
        assertEquals("[4, 5, 6, 7, 8]", open.keySet().toString());
        nothing("8", "8a");
        assertTrue(open.containsKey("8a"));
        scan.want(scan.rows.get(8));
        nothing("4");
        stream("8a");
        assertTrue(ready.isEmpty());
        nothing("9");
        scan.want(scan.rows.get(7));
        assertEquals("[9>nothing, 8>8a]", ready.toString());
    }

    @Test
    public void aRefusedOneGetsASecondChance() {
        scan.add(numbers(1));
        scan.want(scan.rows.get(0));
        refused("1");
        assertTrue(open.containsKey("1"));
        assertTrue(ready.isEmpty());
        refused("1");
        assertEquals("[1>nothing]", ready.toString());
        assertTrue(open.isEmpty());
    }

    @Test
    public void aPauseStopsAllAndLosesNothing() {
        scan.add(numbers(6));
        stream("1");
        scan.pause();
        assertTrue(open.isEmpty());
        scan.add(numbers(7));
        assertTrue(open.isEmpty());
        scan.resume();
        assertEquals("[2, 3, 4, 5]", open.keySet().toString());
        assertEquals(1, scan.found.size());
    }

    @Test
    public void onAHugePageTheRestWaitsForATap() {
        scan.add(numbers(100));
        while (!open.isEmpty()) nothing(open.keySet().iterator().next());
        assertEquals(60, scan.checked());
        assertTrue(scan.left(scan.rows.get(80)));
        scan.want(scan.rows.get(80));
        stream("81");
        assertEquals("[81>81]", ready.toString());
    }

    @Test
    public void whatWorkedTheLastTimeComesFirst() {
        List<String> order = new ArrayList<>();
        Map<String, LinkCheck.Done> going = new LinkedHashMap<>();
        LinkScan again = new LinkScan(PAGE, List.of(SITE + "80", SITE + "80a", SITE + "6"), (url, from, done) -> {
            order.add(url.substring(SITE.length()));
            going.put(url.substring(SITE.length()), done);
            return () -> { };
        }, this, 4, 150);
        again.add(numbers(80));
        assertEquals("also one that is far down", "[6, 80, 1, 2]", order.toString());
        going.get("80").done(null, null, false, links("80b", "80a"));
        assertEquals("and straight on behind it", "80a", order.get(4));
        going.get("80a").done(new Found("app"), new Found.Item(), false, null);
        assertTrue("it may be the site's own", again.ways().isEmpty());
        for (String name : new String[]{"6", "1", "2"}) going.get(name).done(null, null, false, links("80a"));
        assertTrue("it is", again.ways().isEmpty());
    }
}
