package com.carsoreo.streamcast.phone;

import android.os.Looper;

import com.carsoreo.streamcast.link.Found;
import com.carsoreo.streamcast.link.OnNow;
import com.carsoreo.streamcast.link.PageLinks;
import com.carsoreo.streamcast.link.Saved;
import com.carsoreo.streamcast.link.StreamProbe;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/** The way round the saved pages, with a stand-in for the browser: the test answers in its place. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class RoundsTest implements Rounds.Eyes, Rounds.Phone {

    private final Store store = new Store(RuntimeEnvironment.getApplication());
    private final OnNow onNow = OnNow.parse(null, 0);
    private final Rounds rounds = new Rounds(store, onNow, this, this, () -> { });
    private final Map<String, LinkCheck.Done> open = new LinkedHashMap<>();
    private final Map<String, Consumer<Boolean>> asked = new LinkedHashMap<>();
    private final List<String> opened = new ArrayList<>();
    private long now = 1_766_600_000_000L, received;
    private boolean mayLoad = true, tight;

    @Before
    public void start() {
        store.saved(Saved.parse(null));
    }

    @Override
    public Runnable check(String url, String from, LinkCheck.Done done) {
        String name = url.substring(8);
        assertFalse("twice at once: " + name, open.containsKey(name));
        open.put(name, done);
        opened.add(name);
        return () -> open.remove(name);
    }

    @Override
    public Runnable again(Found among, Found.Item item, String page, Consumer<Boolean> plays) {
        String name = page.substring(8);
        asked.put(name, plays);
        return () -> asked.remove(name);
    }

    @Override
    public long now() {
        return now;
    }

    @Override
    public long received() {
        return received;
    }

    @Override
    public boolean mayLoad() {
        return mayLoad;
    }

    @Override
    public boolean sparing() {
        return false;
    }

    @Override
    public boolean tight() {
        return tight;
    }

    private void save(String... pages) {
        Saved saved = store.saved();
        for (String page : pages) saved = saved.with("https://" + page, page.substring(0, page.indexOf('.')));
        store.saved(saved);
    }

    private void wait(int ms) {
        now += ms;
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private void run() {
        rounds.run(true);
        wait(0);
    }

    /** "one.example/a=North - South" is a link with its words. */
    private static PageLinks links(String page, String... links) {
        try {
            JSONArray all = new JSONArray();
            for (String link : links) all.put(new JSONObject().put("url", "https://" + link.split("=")[0]).put("name", link.split("=")[1]).put("headings", new JSONArray().put("Football")));
            return PageLinks.of(null, new JSONObject().put("page", "https://" + page).put("links", all).toString(), url -> false);
        } catch (JSONException e) {
            throw new AssertionError(e);
        }
    }

    private void nothing(String name, String... links) {
        wait(SITE_PAUSE);
        open.remove(name).done(null, null, false, links(name, links));
        wait(SITE_PAUSE);
    }

    private static final int SITE_PAUSE = 600;

    private void plays(String name, String... links) {
        Found found = new Found("app");
        Found.Item item = found.request("https://cdn.example/" + name + ".m3u8", Map.of(), null, now);
        item.facts = new StreamProbe.Facts();
        item.facts.live = true;
        item.facts.height = 720;
        LinkCheck.Done done = open.remove(name);
        wait(SITE_PAUSE);
        done.trying();
        done.done(found, item, false, links.length == 0 ? null : links(name, links));
        wait(SITE_PAUSE);
    }

    private String list() {
        return onNow.entries(now).stream().map(e -> e.title + e.ways.size()).collect(Collectors.joining(" "));
    }

    private String open() {
        return new TreeSet<>(open.keySet()).toString();
    }

    @Test
    public void streamsOfAllPagesInOneList() {
        save("one.example/", "two.example/", "three.example/");
        run();
        assertEquals("three pages at a time", "[one.example/, three.example/, two.example/]", open());
        nothing("one.example/", "one.example/a=North - South", "one.example/b=East - West");
        plays("one.example/a");
        assertEquals("there before the other pages are read", "North - South1", list());
        nothing("two.example/", "two.example/x=South vs North");
        plays("three.example/");
        nothing("one.example/b");
        assertTrue(rounds.busy());
        plays("two.example/x");
        assertEquals("North - South2 three1", list());
        assertFalse(rounds.busy());
        OnNow.Way way = onNow.at("https://one.example/a");
        assertEquals("Football", way.topic);
        assertEquals("https://one.example/", way.from);
        assertEquals(720, way.height);
        assertEquals("the list of the page knows it too", List.of("https://one.example/a"), store.saved().worked("https://one.example/"));
        assertNotNull(rounds.stream("https://one.example/a", "1", "x"));
        assertNull("one.example/b: nothing", rounds.stream("https://one.example/b", "1", "x"));
    }

    @Test
    public void oneSiteGetsFewerPlacesAndAMoment() {
        save("a.one.example/", "b.one.example/", "c.one.example/", "two.example/");
        run();
        assertEquals("[a.one.example/, b.one.example/, two.example/]", open());
        nothing("two.example/", "two.example/1=A", "two.example/2=B", "two.example/3=C");
        assertEquals("[a.one.example/, b.one.example/, two.example/1]", open());
        for (String name : new String[]{"two.example/1", "two.example/2"}) {
            open.remove(name).done(null, null, false, null);
            wait(0);
        }
        assertEquals("not at once", "[a.one.example/, b.one.example/]", open());
        wait(SITE_PAUSE);
        assertEquals("[a.one.example/, b.one.example/, two.example/3]", open());
    }

    @Test
    public void pagesAndLinksTakeTurns() {
        save("one.example/", "two.example/", "three.example/", "four.example/", "five.example/");
        run();
        nothing("one.example/", "one.example/1=A", "one.example/2=B");
        assertEquals("a link after three pages", "[one.example/1, three.example/, two.example/]", open());
        nothing("two.example/", "two.example/1=A");
        assertEquals("then a page again", "[four.example/, one.example/1, three.example/]", open());
        nothing("three.example/");
        assertEquals("[four.example/, one.example/1, one.example/2]", open());
    }

    private void all(String... links) {
        save("one.example/");
        run();
        nothing("one.example/", links);
    }

    @Test
    public void whatPlaysIsAskedAgainWithoutItsPage() {
        all("one.example/a=Ash - Birch", "one.example/b=Other");
        plays("one.example/a");
        nothing("one.example/b");
        opened.clear();
        wait(Rounds.PLAYS_MS + 15_000);
        assertEquals("[one.example/a]", asked.keySet().toString());
        asked.remove("one.example/a").accept(true);
        wait(0);
        assertEquals("nothing was opened", List.of(), opened);
        assertEquals(now, onNow.entries(now).get(0).seen());
        wait(Rounds.PLAYS_MS + 15_000);
        asked.remove("one.example/a").accept(false);
        wait(0);
        assertTrue("its link may have run out", open.containsKey("one.example/a"));
        nothing("one.example/a");
        assertEquals("", list());
    }

    @Test
    public void manyThatPlayAreAskedOneAfterAnother() {
        String[] links = new String[9];
        for (int i = 0; i < links.length; i++) links[i] = "one.example/" + i + "=Channel " + i;
        all(links);
        for (int i = 0; i < links.length; i++) plays("one.example/" + i);
        opened.clear();
        wait(Rounds.PLAYS_MS + 15_000);
        for (int i = 0; i < links.length; i++) {
            assertTrue(asked.size() <= 6);
            asked.remove(asked.keySet().iterator().next()).accept(true);
            wait(0);
        }
        assertEquals("no page only because the places were taken", List.of(), opened);
        assertEquals(0, asked.size());
    }

    @Test
    public void ofSeveralPagesWithTheSameThingOneIsEnough() {
        all("one.example/a=Ash - Birch", "one.example/b=Birch vs Ash", "one.example/c=Cedar - Elm");
        plays("one.example/a");
        plays("one.example/b");
        plays("one.example/c");
        assertEquals("Ash - Birch2 Cedar - Elm1", list());
        wait(Rounds.PLAYS_MS + 15_000);
        assertEquals(2, asked.size());
        assertTrue(asked.containsKey("one.example/c"));
        for (Consumer<Boolean> one : new ArrayList<>(asked.values())) one.accept(true);
        asked.clear();
        wait(15_000);
        assertEquals(0, asked.size());
    }

    @Test
    public void aSecondRoundOnlyOpensWhatIsDue() {
        all("one.example/a=A", "one.example/b=B");
        nothing("one.example/a", "one.example/a1=Further on");
        nothing("one.example/b");
        nothing("one.example/a1");
        opened.clear();
        wait(Rounds.PAGE_MS + 15_000);
        assertEquals("[one.example/]", open());
        nothing("one.example/", "one.example/a=A", "one.example/b=B", "one.example/c=C");
        wait(1_000);
        assertEquals("only the new one", List.of("one.example/", "one.example/c"), opened);
        nothing("one.example/c");
        opened.clear();
        wait(Rounds.NOTHING_MS);
        nothing("one.example/", "one.example/a=A", "one.example/b=B", "one.example/c=C");
        wait(1_000);
        assertTrue("something may have begun: " + opened, opened.contains("one.example/a"));
    }

    @Test
    public void whatThePageNoLongerLeadsToGoes() {
        all("one.example/a=Ash - Birch", "one.example/b=Cedar - Elm");
        plays("one.example/a");
        plays("one.example/b");
        assertEquals("Ash - Birch1 Cedar - Elm1", list());
        wait(Rounds.PAGE_MS - 20_000);          // both are asked again meanwhile
        for (Consumer<Boolean> one : new ArrayList<>(asked.values())) one.accept(true);
        asked.clear();
        wait(30_000);
        nothing("one.example/", "one.example/b=Fir - Oak");
        wait(1_000);
        assertEquals("the same page may have something else", "Fir - Oak1", list());
    }

    @Test
    public void aSiteThatDoesNotAnswerTakesNothingAway() {
        all("one.example/a=Ash - Birch");
        plays("one.example/a");
        wait(Rounds.PAGE_MS - 20_000);
        for (Consumer<Boolean> one : new ArrayList<>(asked.values())) one.accept(true);
        wait(30_000);
        open.remove("one.example/").done(null, null, false, null);
        wait(1_000);
        assertEquals("Ash - Birch1", list());
    }

    @Test
    public void theLastKnownOnesComeFirst() {
        save("one.example/", "two.example/", "three.example/", "four.example/");
        onNow.plays(new OnNow.Way("https://four.example/a", "https://four.example/", "Ash - Birch", "", true, 0, 0, now - 3_600_000, Set.of("https://four.example/")));
        run();
        assertEquals("[four.example/a, one.example/, two.example/]", open());
        assertEquals("listed meanwhile", "Ash - Birch1", list());
        wait(SITE_PAUSE);
        open.remove("four.example/a").done(null, null, true, null);
        wait(SITE_PAUSE);
        assertEquals("one failure may be bad luck", "Ash - Birch1", list());
        nothing("four.example/a");
        assertEquals("", list());
    }

    @Test
    public void theSitesOwnChannelIsNotTheMatch() {
        all("one.example/a=Ash - Birch", "one.example/b=Cedar - Elm", "one.example/c=Fir - Oak");
        nothing("one.example/a", "one.example/tv=Hub TV", "one.example/a1=Link 1");
        nothing("one.example/b", "one.example/tv=Hub TV");
        nothing("one.example/c", "one.example/tv=Hub TV");
        while (!open.isEmpty()) plays(open.keySet().iterator().next());
        assertEquals("Ash - Birch1", list());

        store.saved(Saved.parse(null));
        rounds.nudge();
        onNow.only(Saved.parse(null), now);
        save("two.example/");
        rounds.nudge();
        wait(0);
        nothing("two.example/", "two.example/a=Ash - Birch", "two.example/b=Cedar - Elm");
        nothing("two.example/a", "two.example/tv=Hub TV");
        nothing("two.example/b", "two.example/tv=Hub TV");
        plays("two.example/tv");
        assertEquals("linked from both: it has its own name", "Hub TV1", list());
    }

    @Test
    public void behindAPageThatPlaysItselfNobodyGoesFar() {
        save("one.example/");
        run();
        plays("one.example/", "one.example/a=News", "one.example/b=Other channel");
        nothing("one.example/a", "one.example/a1=More news");
        plays("one.example/b");
        assertEquals("[]", open());
        assertFalse(rounds.busy());
        assertEquals("one1 Other channel1", list());
    }

    @Test
    public void nothingIsLoadedWhileNobodyLooksOrOnMobileData() {
        save("one.example/", "two.example/");
        mayLoad = false;
        run();
        assertTrue(open.isEmpty());
        mayLoad = true;
        rounds.nudge();
        wait(0);
        nothing("one.example/", "one.example/a=A", "one.example/b=B");
        assertEquals(3, open.size());
        rounds.run(false);
        assertTrue(open.isEmpty());
        wait(3_600_000);
        assertTrue(open.isEmpty());
        run();
        wait(SITE_PAUSE);
        assertTrue("goes on where it was: " + open(), open.containsKey("one.example/a") && open.containsKey("two.example/"));
        mayLoad = false;
        wait(15_000);
        assertTrue(open.isEmpty());
    }

    @Test
    public void limitsForPagesDataAndMemory() {
        String[] pages = new String[600];
        for (int i = 0; i < pages.length; i++) pages[i] = "p" + i + ".example/";
        save(pages);
        run();
        int most = 0;
        while (!open.isEmpty()) {
            most = Math.max(most, open.size());
            nothing(open.keySet().iterator().next());
        }
        assertEquals(3, most);
        assertEquals("a rest after so many", Rounds.PAGES_A_SPELL, opened.size());
        wait(10 * 60_000);
        assertEquals(3, open.size());
        received = Rounds.BYTES_A_SPELL + 1;
        while (!open.isEmpty()) nothing(open.keySet().iterator().next());
        assertEquals("and after so much", Rounds.PAGES_A_SPELL + 3, opened.size());
        tight = true;
        wait(10 * 60_000);
        assertEquals(1, open.size());
    }

    @Test
    public void onePageBehindTwoSavedOnesIsOpenedOnce() {
        save("one.example/", "two.example/");
        run();
        nothing("one.example/", "player.example/7=Ash - Birch");
        nothing("two.example/", "player.example/7=Watch");
        assertEquals("[player.example/7]", open());
        plays("player.example/7");
        assertEquals("Ash - Birch1", list());
        assertEquals(2, onNow.entries(now).get(0).pages().size());
        assertEquals(3, opened.size());
        store.saved(store.saved().without("https://one.example/"));
        onNow.only(Saved.parse(null).with("https://two.example/", ""), now);
        assertEquals(1, onNow.entries(now).get(0).pages().size());
    }

    @Test
    public void whatIsOverBeforeTheRoundIsDoesNotComeBack() {
        save("one.example/");
        run();
        nothing("one.example/", "one.example/a=Ash - Birch", "one.example/b=Other");
        plays("one.example/a");
        wait(Rounds.PLAYS_MS + 15_000);
        asked.remove("one.example/a").accept(false);
        wait(SITE_PAUSE);
        nothing("one.example/a");
        assertEquals("", list());
        nothing("one.example/b");
        assertFalse(rounds.busy());
        assertEquals("", list());
    }

    @Test
    public void anewMeansAnew() {
        all("one.example/a=Ash - Birch", "one.example/b=B");
        plays("one.example/a");
        nothing("one.example/b");
        opened.clear();
        rounds.anew();
        wait(0);
        nothing("one.example/", "one.example/a=Ash - Birch", "one.example/b=B");
        wait(1_000);
        assertEquals("[one.example/a, one.example/b]", open());
        rounds.anew();
        wait(1_000);
        assertEquals("in the middle of a round too", "[one.example/]", open());
        assertEquals("Ash - Birch1", list());
    }

    /** "one.example/a=North - South=30" begins in half an hour. */
    private PageLinks timetable(String page, String... links) throws JSONException {
        JSONArray all = new JSONArray();
        for (String link : links) {
            String[] said = link.split("=");
            all.put(new JSONObject().put("url", "https://" + said[0]).put("name", said[1]).put("starts", said.length < 3 ? 0 : now + Integer.parseInt(said[2]) * 60_000L));
        }
        return PageLinks.of(null, new JSONObject().put("page", "https://" + page).put("links", all).toString(), url -> false);
    }

    @Test
    public void whatWillBeginIsLookedAtWhenItHasBegun() throws JSONException {
        save("one.example/");
        run();
        PageLinks links = timetable("one.example/", "one.example/a=Ash - Birch=12", "one.example/b=Watch=12", "one.example/c=Cedar - Elm");
        open.remove("one.example/").done(null, null, false, links);
        wait(SITE_PAUSE);
        assertEquals("at once, and only what has a name", "Ash - Birch1", list());
        assertTrue(onNow.entries(now).get(0).soon);
        for (String name : new String[]{"one.example/a", "one.example/b", "one.example/c"}) nothing(name);
        assertEquals("Ash - Birch1", list());
        opened.clear();
        wait(Rounds.PAGE_MS + 15_000);
        open.remove("one.example/").done(null, null, false, links);
        wait(SITE_PAUSE);
        assertEquals("not looked at again before", "[]", open());
        wait(2 * 60_000);
        assertEquals("it has begun: no need to wait for the page's turn", "[one.example/]", open());
        open.remove("one.example/").done(null, null, false, links);
        wait(2 * SITE_PAUSE);
        assertTrue(open(), open().contains("one.example/a"));
        plays("one.example/a");
        assertEquals("Ash - Birch1", list());
        assertFalse(onNow.entries(now).get(0).soon);
    }

    @Test
    public void whatIsHiddenIsNotLookedAt() {
        save("one.example/", "two.example/");
        onNow.marks.hidePage("https://two.example/", now + 3_600_000);
        run();
        assertEquals("[one.example/]", open());
        nothing("one.example/", "one.example/a=Ash - Birch");
        plays("one.example/a");
        assertFalse(rounds.busy());
        onNow.marks.hide(onNow.entries(now).get(0), 0);
        wait(Rounds.PLAYS_MS + 15_000);
        assertEquals("[]", asked.keySet().toString());
        onNow.marks.show(onNow.marks.hidden(now).get(1));
        rounds.nudge();
        wait(0);
        assertEquals("[two.example/]", open());
    }
}
