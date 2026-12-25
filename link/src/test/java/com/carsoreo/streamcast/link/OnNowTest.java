package com.carsoreo.streamcast.link;

import org.junit.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * When streams of several pages are one entry. The rule:
 *
 * 1. The words have to be the same, all of them. For a match, the two sides may stand in either order, and what stands around them on every
 *    second site ("Watch", "LIVE", "HD", "Link 2", the time) does not count, nor does "FC" when only one says it. In everything else, each
 *    word counts. "North at South" and "North-South" have two sides when another page is sure of them.
 * 2. The words have to name one thing: two sides, or three words that are not of the kind that half of all sites use. "Channel 1" and "Evening
 *    News" name nothing. Then only an equal length to the second tells that two videos are one. "LA - NY" needs the same league or time as well.
 * 3. Nothing else that is known may speak against it: one live and one not, another length, another league or sport, women, juniors,
 *    highlights, another court, round or group, another time on the same page, another start.
 * 4. "Premier League" is football when a page says so, and none says something else.
 * 5. One that would fit two others which do not fit each other stays alone.
 *
 * When in doubt they stay apart: the same thing twice in the list is a small nuisance, two things in one entry are wrong.
 */
public class OnNowTest {

    private static final long NOW = 1_766_600_000_000L;
    private static final String A = "https://a.example/", B = "https://b.example/", C = "https://c.example/";

    private final OnNow now = OnNow.parse(null, NOW);

    private static OnNow.Way way(String page, String name, String topic, long ms) {
        return new OnNow.Way(page + Integer.toHexString((name + topic).hashCode()), page, name, topic, ms == 0, 720, ms, NOW, Set.of(page));
    }

    private static boolean same(OnNow.Way a, OnNow.Way b) {
        return OnNow.same(a, b, new Said(List.of(a, b)));
    }

    private static boolean same(String a, String topicA, String b, String topicB) {
        boolean same = same(way(A, a, topicA, 0), way(B, b, topicB, 0));
        assertEquals("either way round", same, same(way(B, b, topicB, 0), way(A, a, topicA, 0)));
        return same;
    }

    private static boolean same(String a, String b) {
        return same(a, "", b, "");
    }

    @Test
    public void aMatchIsTheSameHoweverASiteWritesIt() {
        for (String other : new String[]{"North vs South", "North v. South", "South @ North", "SOUTH - NORTH", "North – South", "Watch North vs South Live Stream Free", "LIVE: North vs South", "LIVE North vs South",
                "19:00 North - South", "7:00 PM ET North vs South", "North vs South 720p", "North vs South (HD)", "North - South · Link 2", "🔴 North vs South", "Nórth vs South", "North vs South Stream 3"}) assertTrue(other, same("North - South", other));
    }

    @Test
    public void everyOtherWordInTheNamesMakesItAnotherMatch() {
        for (String other : new String[]{"North - South U21", "North II - South", "North City - South", "North Women - South Women", "North - South West", "North - West", "North - South - East",
                "North vs South, Court 2", "North vs South (Highlights)", "North vs South · Camera 2", "North 2-1 South", "Live Oak - South", "North", "South", "North and South", "North, South"}) assertFalse(other, same("North - South", other));
        assertFalse("a town, not a live stream", same("Live Oak - South", "Oak - South"));
        assertFalse("three names", same("North - South - East", "North - South - West"));
        assertFalse("each word has its side", same("North East - South", "North - East South"));
    }

    @Test
    public void aClubWithAndWithoutItsLetters() {
        for (String other : new String[]{"FC North - South", "North FC vs South", "1. FC North - South AFC", "SC North - SC South"}) assertTrue(other, same("North - South", other));
        assertFalse("two clubs of one town", same("FC North - South", "SC North - South"));
        assertFalse(same("FC North II - South", "North - South"));
        assertFalse("they are the names", same("AFC - NFC", "FC - SC"));
        assertTrue(same("FC North - SC North", "SC North vs FC North"));
        assertFalse(same("FC North - SC North", "FC North - East"));
        now.plays(way(A, "North - South", "", 0));
        now.plays(way(B, "FC North - South", "", 0));
        now.plays(way(C, "SC North - South", "", 0));
        assertEquals("nobody knows to which", "North - South(a) FC North - South(b) SC North - South(c)", entries());
    }

    @Test
    public void whatMayHaveTwoSidesHasThemWhenAnotherPageIsSure() {
        for (String loose : new String[]{"North at South", "Watch North at South Live", "North-South", "North–South", "North -South"}) {
            assertTrue(loose, same(loose, "South vs North"));
            assertFalse(loose + " may be a concert or one name", same(loose, loose));
        }
        assertTrue("where it is about sport", same("North at South", "Basketball", "North at South", "Basketball"));
        assertTrue(same("7:00 PM North at South", "7:00 PM North at South"));
        assertTrue("words enough, as for all that is no match", same("Los Angeles Bears at River Wolves", "Los Angeles Bears at River Wolves"));
        for (String other : new String[]{"North-South-East", "North-East - South", "look at south", "North at South at East", "Saint-North - South"}) assertFalse(other, same(other, "North - South"));
        assertFalse(same("Live at South", "Live - South"));
        assertEquals("Lakers at Celtics", Title.of("7:00 PM ET Lakers at Celtics HD").text);
        assertFalse(Title.of("Queen at Wembley").match);
        now.plays(way(A, "North at South", "", 0));
        now.plays(way(B, "South vs North", "", 0));
        now.plays(way(C, "North-South", "", 0));
        assertEquals("the sure one says it", "South vs North(abc)", entries());
        assertTrue(now.entries(NOW).get(0).match);
        now.plays(way(A, "Spider-Man Far Away", "Films", 0));
        now.plays(way(B, "Spider Man: Far Away", "Films", 0));
        assertTrue(entries(), entries().contains("Spider-Man Far Away(ab)"));
    }

    @Test
    public void theLeagueMayStandBehind() {
        for (String other : new String[]{"North vs South | Premier League", "North vs South (Premier League)", "North vs South - Premier League", "North - South, Premier League"}) {
            assertTrue(other, same("North - South", other));
            assertTrue(other, same("Premier League: North vs South", other));
            assertFalse(other, same("North - South", "Basketball", other + " Football", ""));
            assertFalse("another league", same("Second Division: North vs South", other));
            assertEquals("Premier League", Title.of(other).topic);
            assertEquals(13, Title.of(other).text.length() + (other.contains(" - S") ? 0 : -1));
        }
        assertTrue("a sentence is no league", same("All the best matches of this long and cold weekend: North vs South", "North - South"));
        assertTrue(same("North vs South | Women", "Women's Football", "North vs South (Women)", ""));
        assertFalse(same("North vs South | Women's Premier League", "North vs South | Premier League"));
        for (String other : new String[]{"North vs South | Tactics", "North vs South | Camera", "North vs South | Press Room", "North vs South | League Draw", "North vs South | Interviews"}) assertFalse(other, same("North vs South", other));
        assertFalse("nobody says that it is a league", same("North vs South | NBX", "North vs South"));
        assertTrue("here it is a heading", same("North vs South | NBX", "", "North vs South", "NBX"));
        now.plays(way(A, "North vs South | NBX", "", 0));
        now.plays(way(B, "North vs South", "", 0));
        now.plays(way(C, "East vs West", "NBX", 0));
        assertEquals("and there is one elsewhere", "North vs South | NBX(ab) East vs West(c)", entries());
    }

    private static OnNow.Way under(OnNow.Way way, String over) {
        return way.under(over);
    }

    @Test
    public void aLeagueIsTheSportThatAPageSaysItIs() {
        OnNow.Way league = way(A, "North - South", "Premier League", 0), football = way(B, "North - South", "Football", 0);
        assertFalse("nobody has said so", same(league, football));
        assertTrue(same(under(league, "Live Football"), football));
        assertFalse(same(under(league, "Cricket"), football));
        assertFalse("two leagues", same(under(league, "Football"), under(way(B, "North - South", "Second Division", 0), "Football")));
        assertFalse(same(under(league, "Football"), way(B, "North - South", "Women's Football", 0)));
        assertFalse(same(under(league, "Football · Women"), football));
        assertFalse(same(under(way(A, "North - South", "Ice Hockey", 0), "Women"), way(B, "North - South", "Ice Hockey", 0)));
        now.plays(league);
        now.plays(football);
        now.plays(way(B, "Left - Right", "Football", 0));
        assertEquals("Football[Left - Right, North - South] Premier League[North - South]", groups(false, ""));
        now.plays(under(way(C, "East - West", "Premier League", 0), "Football"));
        assertEquals("another page has said so", "Football[East - West, Left - Right, North - South]", groups(false, ""));
        assertEquals(2, now.entries(NOW).get(0).ways.size());
        OnNow.Group group = now.groups(SAVED, false, "", NOW).get(0);
        assertEquals("the heading is not all there is to say", "[false, true, false]", group.entries.stream().map(group::says).collect(Collectors.toList()).toString());
        now.plays(under(way(C, "Upper - Lower", "Premier League", 0), "Basketball"));
        assertEquals("they do not agree: then nobody knows", "Football[East - West, Left - Right, North - South] Premier League[North - South, Upper - Lower]", groups(false, ""));
    }

    @Test
    public void leaguesStayWhereNobodySaysOnlyTheSport() {
        now.plays(under(way(A, "North - South", "Premier League", 0), "Football"));
        now.plays(under(way(A, "East - West", "Second Division", 0), "Football"));
        now.plays(way(B, "Upper - Lower", "College Football", 0));
        assertEquals("College Football[Upper - Lower] Premier League[North - South] Second Division[East - West]", groups(false, ""));
        now.plays(way(C, "Left - Right", "LIVE FOOTBALL", 0));
        assertEquals("College Football[Upper - Lower] LIVE FOOTBALL[East - West, Left - Right, North - South]", groups(false, ""));
        now.plays(under(way(C, "Hill vs Dale", "", 0), "Football"));
        now.plays(way(C, "This vs That", "", 0));
        assertEquals("one group without a topic", "MATCHES[Hill vs Dale, This vs That]", groups(false, "").replaceFirst(".*] (?=MATCHES)", ""));
        now.marks.add("left");
        assertEquals("the one with the name of the sport stands elsewhere", "FAVOURITES[Left - Right] College Football[Upper - Lower] Premier League[North - South] Second Division[East - West]", groups(false, "").split(" MATCHES")[0]);
    }

    @Test
    public void sportsOfOneName() {
        String[][] two = {{"Rugby League", "Rugby Union"}, {"American Football", "Australian Football"}, {"Ice Hockey", "Field Hockey"}, {"Football", "Soccer"}, {"Tennis", "Table Tennis"}, {"Rugby Sevens", "Rugby"}, {"Serie A", "Serie B"}, {"Group C", "Group D"},
                {"Football Group C", "Football Group D"}, {"Nations League A", "Nations League B"}};
        for (String[] one : two) assertFalse(one[0], same("North - South", one[0], "North - South", one[1]));
        String[][] same = {{"Rugby League", "Rugby"}, {"Hockey", "Ice Hockey"}, {"Fútbol", "Fussball"}, {"Soccer", "Futebol"}, {"Group C", ""}, {"Group B", ""}, {"World Cup Group C", "World Cup"}};
        assertTrue(same("North vs South | Group C", "North vs South"));
        assertFalse(same("North vs South | Group C", "North vs South (Group D)"));
        for (String[] one : same) assertTrue(one[0], same("North - South", one[0], "North - South", one[1]));
        assertFalse(same("Group C: North vs South", "Group D: North vs South"));
        assertFalse("the second team", same("North - South", "Football B", "North - South", "Football"));
        now.plays(way(A, "North - South", "Ice Hockey", 0));
        now.plays(way(B, "East - West", "Field Hockey", 0));
        assertEquals("Field Hockey[East - West] Ice Hockey[North - South]", groups(false, ""));
    }

    @Test
    public void veryShortNamesNeedMore() {
        assertFalse("Los Angeles and New York have many teams", same("LA - NY", "NY vs LA"));
        assertFalse(same("LA - NY", "Basketball", "LA - NY", ""));
        assertTrue(same("LA - NY", "Basketball", "LA - NY", "Live Basketball"));
        assertTrue(same("19:00 LA - NY", "19:00 LA - NY"));
        assertFalse(same("19:00 LA - NY", "20:00 LA - NY"));
        assertTrue(same(begins(A, "LA - NY", 10), begins(B, "NY - LA", 10)));
        assertTrue("one of them says enough", same("PSV - Lyonnais", "Lyonnais vs PSV"));
    }

    /** As 1.2 has kept them. */
    @Test
    public void favouritesOfTheVersionBefore() {
        for (String[] one : new String[][]{{"FC North - South", "fc north / south"}, {"Lakers at Celtics", "lakers at celtics @ a.example"}, {"7:00 PM Lakers at Celtics", "7 00 pm lakers at celtics"},
                {"North-South", "north south @ a.example"}, {"North vs South | Premier League", "north / south"}, {"Channel 5", "channel 5 @ a.example"}, {"Harbour Lighthouse Eagle", "harbour lighthouse eagle"}}) {
            OnNow kept = OnNow.parse("{\"favourites\": [\"" + one[1] + " # \"]}", NOW);
            kept.plays(way(A, one[0], "", 0));
            OnNow.Entry entry = kept.entries(NOW).get(0);
            assertTrue(one[0], entry.favourite);
            kept.marks.favourite(entry, false);
            assertFalse(one[0], kept.entries(NOW).get(0).favourite);
            kept.marks.favourite(entry, true);
            assertTrue(one[0], kept.entries(NOW).get(0).favourite);
        }
    }

    @Test
    public void marksThatMakeAnotherWord() {
        assertFalse("Paris and Bali", same("パリ - 東京", "バリ - 東京"));
        assertFalse(same("काल - मुंबई", "किला - मुंबई"));
        assertTrue(same("काल - मुंबई", "मुंबई vs काल"));
        assertTrue("an accent, as ever", same("Йорк - Ёлка", "Иорк - Елка"));
        assertTrue(same("الأهلي - الهلال", "الاهلي - الهلال"));
        assertTrue("a sign with a mark is a sign", same("❤️ North - South", "North - South"));
    }

    @Test
    public void whatStandsAroundAMatchMayNotSpeakAgainstIt() {
        assertTrue("one page says more", same("North - South", "Football", "North - South", ""));
        assertTrue(same("North - South", "Football", "North - South", "Live Football"));
        assertTrue(same("Premier League: North vs South", "", "North vs South", "Premier League"));
        assertFalse("two sports", same("North - South", "Football", "North - South", "Basketball"));
        assertFalse("a league is not only called league", same("North - South", "Football League", "North - South", "Basketball League"));
        for (String topic : new String[]{"Women", "Women's Football", "U19", "Football Highlights", "Esports", "Second Team: Reserves"}) {
            assertFalse(topic, same("North - South", topic, "North - South", ""));
            assertFalse(topic, same("North - South", topic, "North - South", "Football"));
        }
        assertFalse(same("Women: North vs South", "", "North vs South", ""));
        assertFalse("too long for a topic", same("Women's Champions League Quarter-finals Second Leg: North vs South", "", "North vs South", ""));
        assertFalse("two sports of one league", same("North - South", "College Football", "North - South", "College Basketball"));
        assertTrue(same("North - South", "College Football", "North - South", "NCAA Football"));
        for (String topic : new String[]{"U-19", "Football U 19", "U19s", "16U Football", "Table Football", "Wheelchair Football", "Football Pregame"}) assertFalse(topic, same("North - South", topic, "North - South", "Football"));
        assertTrue(same("North - South", "Football U-19", "North - South", "U19 Football"));
        assertFalse(same("Round 3: North vs South", "", "Round 4: North vs South", ""));
    }

    @Test
    public void ordinalsAreNumbersToo() {
        now.plays(way(A, "North vs South", "1st XI", 0));
        now.plays(way(B, "North vs South", "2nd XI", 0));
        now.plays(way(C, "South vs North", "XI 2", 0));
        assertEquals(2, now.entries(NOW).size());
    }

    @Test
    public void otherTimes() {
        assertTrue("another time zone", same("19:00 North - South", "13:00 North - South"));
        assertFalse("no time zone is 20 minutes off", same("19:00 North - South", "19:20 North - South"));
        assertFalse("on one page there is only one time zone", same(way(A, "19:00 North - South", "", 0), way(A, "21:00 North - South", "", 0)));
        assertFalse("nor two headings for one match", same(way(A, "North - South", "Gold", 0), way(A, "North - South", "Silver Cup", 0)));
    }

    @Test
    public void whatIsNoMatchNeedsMoreWords() {
        assertTrue(same("Harbour Lighthouse Eagle Nest", "harbour lighthouse: eagle nest"));
        for (String name : new String[]{"Channel 1", "Evening News", "Live", "Football", "World News Live", "The Harbour", "Harbour Webcam", "News - Sport", "hub"}) assertFalse(name + " may be anything", same(name, name));
        assertFalse("each word counts", same("Harbour Lighthouse Eagle Nest", "Harbour Lighthouse Eagle Nest 2"));
        assertFalse(same("Free Harbour Lighthouse Eagle", "Harbour Lighthouse Eagle"));
        assertFalse(same("Harbour Lighthouse Eagle · Link 1", "Harbour Lighthouse Eagle · Link 2"));
        assertTrue("but for the quality", same("Harbour Lighthouse Eagle (HD)", "Harbour Lighthouse Eagle 1080p"));
    }

    private static boolean videos(String a, long msA, String b, long msB) {
        return same(way(A, a, "", msA), way(B, b, "", msB));
    }

    @Test
    public void videosAreTheSameWhenTheyAreEquallyLong() {
        assertTrue(videos("The Long Clip", 5_400_000, "The Long Clip", 5_401_200));
        assertFalse(videos("The Long Clip", 5_400_000, "The Long Clip", 5_460_000));
        assertFalse("many are called that", videos("Episode 3", 1_320_000, "Episode 3", 1_320_000));
        assertFalse(videos("North vs South", 5_400_000, "North vs South", 600_000));
        assertFalse("a match and its recording", videos("North vs South", 0, "North vs South", 5_400_000));
        assertFalse("another part", videos("The Long Clip Part 1", 5_400_000, "The Long Clip Part 2", 5_400_000));
    }

    private String entries() {
        return now.entries(NOW).stream().map(e -> e.title + e.ways.stream().map(w -> w.url.substring(8, 9)).sorted().collect(Collectors.joining("", "(", ")"))).collect(Collectors.joining(" "));
    }

    @Test
    public void oneThatFitsTwoOthersStaysAlone() {
        now.plays(way(C, "North - South", "", 0));
        now.plays(way(A, "North - South", "Football", 0));
        assertEquals("North - South(ac)", entries());
        now.plays(way(B, "North - South", "Basketball", 0));
        assertEquals("North - South(c) North - South(a) North - South(b)", entries());
    }

    @Test
    public void onePageIsOneWayFromWhereverItIsLinked() {
        String url = "https://player.example/7";
        now.plays(new OnNow.Way(url, A, "North vs South", "", true, 720, 0, NOW, Set.of(A)));
        now.plays(new OnNow.Way(url, B, "Watch", "", true, 1080, 0, NOW + 1, Set.of(B)));
        OnNow.Entry entry = now.entries(NOW).get(0);
        assertEquals("the name that says more", "North vs South", entry.title);
        assertEquals(1080, entry.height());
        assertEquals(Set.of(A, B), entry.pages());
        now.gone(url, A);
        now.gone(url, "https://never.example/");
        assertEquals(Set.of(B), now.at(url).pages);
        now.only(Saved.parse(null).with(A, ""), NOW);
        assertNull(now.at(url));
        now.plays(new OnNow.Way(url, A, "North vs South", "", true, 720, 0, NOW, Set.of(A)));
        now.plays(new OnNow.Way(url, A, "East vs West", "", true, 720, 0, NOW, Set.of(A)));
        assertEquals("the page itself says something new", "East vs West", now.entries(NOW).get(0).title);
    }

    private String best() {
        return now.entries(NOW).get(0).ways.stream().map(w -> w.url.substring(8, 9)).collect(Collectors.joining());
    }

    @Test
    public void whatWorkedLastComesFirst() {
        for (String page : new String[]{A, B, C}) now.plays(way(page, "North - South", "", 0));
        assertEquals("abc", best());
        now.tried(way(B, "North - South", "", 0).url, true, NOW - 5_000);
        now.tried(C + "another", true, NOW - 1_000);
        assertEquals("the page, or else its site", "cba", best());
        now.tried(C + "another", false, NOW);
        assertEquals("bac", best());
        assertEquals("failures are forgotten", "bac", now.entries(NOW + 7 * 3_600_000L).get(0).ways.stream().map(w -> w.url.substring(8, 9)).collect(Collectors.joining()));
        for (int i = 0; i < 500; i++) now.tried("https://x" + i + ".example/", true, NOW);
        assertTrue(now.toJson().length() < 20_000);
    }

    private static final Saved SAVED = Saved.parse(null).with(A, "Hub").with(B, "Second page").with(C, "Films");

    private String groups(boolean byPage, String search) {
        return now.groups(SAVED, byPage, search, NOW).stream().map(g -> (g.name.isEmpty() ? g.kind.toString() : g.name) + g.entries.stream().map(e -> e.title).collect(Collectors.toList())).collect(Collectors.joining(" "));
    }

    @Test
    public void groupsInTheWordsOfTheSites() {
        now.plays(way(A, "North - South", "Football", 0));
        now.plays(way(B, "South vs North", "", 0));
        now.plays(way(B, "East - West", "FOOTBALL", 0));
        now.plays(way(B, "Upper vs Lower", "", 0));
        now.plays(way(C, "The Long Clip", "", 60_000));
        now.plays(way(A, "Channel 5", "", 0));
        now.plays(way(A, "Eagle Nest", "", 0));
        now.plays(way(A, "Channel 11", "", 0));
        assertEquals("Football[East - West, North - South] MATCHES[Upper vs Lower] CHANNELS[Channel 5, Channel 11] LIVE[Eagle Nest] VIDEOS[The Long Clip]", groups(false, ""));
        assertEquals("https://a.example/[Channel 5, Channel 11, Eagle Nest, North - South] https://b.example/[East - West, North - South, Upper vs Lower] https://c.example/[The Long Clip]", groups(true, ""));
        assertEquals("Football[North - South]", groups(false, "  sou NORTH"));
        assertEquals("the page's name counts too", "VIDEOS[The Long Clip]", groups(false, "films"));
        assertEquals("", groups(false, "orth"));
    }

    @Test
    public void favouritesAreKnownByTheirTitle() {
        now.plays(way(A, "North - South", "Football", 0));
        now.plays(way(A, "Channel 5", "", 0));
        for (OnNow.Entry entry : now.entries(NOW)) now.marks.favourite(entry, true);
        for (OnNow.Way way : now.ways()) now.gone(way.url);
        now.plays(way(B, "South vs North", "", 0));
        now.plays(way(B, "Channel 5", "", 0));
        assertEquals("another site's Channel 5 is another channel", "FAVOURITES[South vs North] CHANNELS[Channel 5]", groups(false, ""));
        now.plays(way(B, "North vs South", "Basketball", 0));
        assertEquals("another sport", "FAVOURITES[South vs North] Basketball[North vs South] CHANNELS[Channel 5]", groups(false, ""));
        now.gone(way(B, "North vs South", "Basketball", 0).url);
        now.marks.favourite(now.entries(NOW).get(0), false);
        assertEquals("MATCHES[South vs North] CHANNELS[Channel 5]", groups(false, ""));
    }

    @Test
    public void aWordPutsItOnTopWhateverPageItIsOn() {
        now.plays(way(A, "Lake Bears - River Wolves", "Ice Hockey", 0));
        now.plays(way(B, "River Wolves vs Hill Foxes", "", 0));
        now.plays(way(B, "Wolverhampton vs Hill", "", 0));
        now.plays(way(C, "Channel 5", "", 0));
        assertTrue(now.marks.add(" Wolves "));
        assertFalse("there already", now.marks.add("WÓLVES"));
        assertFalse("no word", now.marks.add(" - "));
        assertEquals("FAVOURITES[Lake Bears - River Wolves, River Wolves vs Hill Foxes] MATCHES[Wolverhampton vs Hill] CHANNELS[Channel 5]", groups(false, ""));
        assertEquals("on its page it is not shown again", "FAVOURITES[Lake Bears - River Wolves, River Wolves vs Hill Foxes] https://b.example/[Wolverhampton vs Hill] https://c.example/[Channel 5]", groups(true, ""));
        assertEquals(List.of("Wolves"), now.entries(NOW).get(0).words);
        now.marks.add("hockey");
        now.marks.remove("wolves");
        assertEquals("a topic too", "FAVOURITES[Lake Bears - River Wolves]", groups(false, "").substring(0, 37));
        now.marks.remove("Hockey");
        assertTrue(now.marks.add("FC Hill"));
        assertEquals("other pages leave the FC out", "FAVOURITES[River Wolves vs Hill Foxes, Wolverhampton vs Hill]", groups(false, "").substring(0, 61));
        now.marks.remove("Hill");
        assertTrue(now.marks.words().isEmpty());
        now.marks.add("river wolves hill");
        assertEquals("each name by itself, and the words in their order", "Ice Hockey", groups(false, "").substring(0, 10));
        assertEquals(List.of("River Wolves", "Hill Foxes"), now.entries(NOW).get(1).teams);
    }

    @Test
    public void whatIsHiddenComesBack() {
        now.plays(way(A, "North - South", "Football", 0));
        now.plays(way(A, "Channel 5", "", 0));
        now.plays(way(B, "Channel 5", "", 0));
        OnNow.Entry match = now.entries(NOW).get(0), channel = now.entries(NOW).get(1);
        now.marks.favourite(match, true);
        now.marks.hide(match, NOW + 1_000);
        now.marks.hide(channel, 0);
        assertEquals("not that of another site; and hidden is hidden, also a favorite", "CHANNELS[Channel 5]", groups(false, ""));
        assertEquals(List.of("Channel 5", "North - South"), now.marks.hidden(NOW).stream().map(one -> one.title).collect(Collectors.toList()));
        OnNow later = OnNow.parse(now.toJson(), NOW + 1_000);
        assertEquals("the day is over", 1, later.marks.hidden(NOW + 1_000).size());
        assertTrue(now.marks.isHidden(match, NOW));
        now.marks.show(now.marks.hidden(NOW).get(1));
        assertEquals("FAVOURITES[North - South] CHANNELS[Channel 5]", groups(false, ""));
        assertEquals("only for a day", 1, now.marks.hidden(NOW + 1_000).size());
    }

    @Test
    public void aHiddenPage() {
        now.plays(way(A, "North - South", "", 0));
        now.plays(way(B, "North - South", "", 0));
        now.plays(way(B, "Channel 5", "", 0));
        now.marks.hidePage(B, 0);
        now.only(SAVED, NOW);
        assertEquals(1, now.ways().size());
        assertEquals(List.of(A, C), now.marks.shown(SAVED, NOW).stream().map(page -> page.url).collect(Collectors.toList()));
        assertEquals(B, now.marks.hidden(NOW).get(0).page);
        now.only(SAVED.without(B), NOW);
        assertTrue("no longer saved, no longer hidden", now.marks.hidden(NOW).isEmpty());
    }

    @Test
    public void todayGoesOnUntilTheNextMorning() {
        ZoneId home = ZoneId.of("America/New_York");
        for (String[] one : new String[][]{{"2025-12-25T20:00", "2025-12-26T05:00"}, {"2025-12-25T23:30", "2025-12-26T05:00"}, {"2025-12-26T01:00", "2025-12-27T05:00"}, {"2025-12-26T04:50", "2025-12-27T05:00"},
                {"2025-12-26T08:00", "2025-12-27T05:00"}, {"2025-11-01T20:00", "2025-11-02T05:00"}}) {
            assertEquals(one[0], one[1], LocalDateTime.ofInstant(Instant.ofEpochMilli(Marks.endOfDay(LocalDateTime.parse(one[0]).atZone(home).toInstant().toEpochMilli(), home)), home).toString());
        }
    }

    private static final long MINUTE = 60_000;

    private OnNow.Way begins(String page, String name, long in) {
        return way(page, name, "", 0).starting(NOW + in * MINUTE);
    }

    @Test
    public void whatWillBegin() {
        now.soon(A, List.of(begins(A, "East - West", 90), begins(A, "North - South", 40), begins(A, "Upper - Lower", 60 * 20), begins(A, "Left - Right", -5)));
        now.soon(B, List.of(begins(B, "South vs North", 45), begins(B, "West vs East", 60 * 5)));
        now.plays(way(C, "Channel 5", "", 0));
        assertEquals("the next first; the same match, unless it is another hour", "CHANNELS[Channel 5] SOON[North - South, East - West, West vs East]", groups(false, ""));
        assertEquals("SOON[North - South]", groups(true, "south"));
        assertEquals(NOW + 40 * MINUTE, now.groups(SAVED, false, "", NOW).get(1).entries.get(0).starts());
        now.marks.add("West");
        assertEquals("FAVOURITES[East - West, West vs East]", groups(false, "").substring(0, 37));
        now.marks.remove("West");
        String kept = OnNow.parse(now.toJson(), NOW).toJson();
        assertEquals("what has begun is not kept", 5, OnNow.parse(kept, NOW).entries(NOW).size() + 1);
        assertEquals(kept, OnNow.parse(kept, NOW).toJson());
        now.plays(way(C, "South vs North", "", 0));
        assertEquals("it plays already", "MATCHES[South vs North] CHANNELS[Channel 5] SOON[East - West, West vs East]", groups(false, ""));
        now.soon(A, List.of());
        assertEquals("the page no longer says so", "SOON[West vs East]", groups(false, "west"));
        now.only(Saved.parse(null).with(C, ""), NOW);
        assertEquals("", groups(false, "west"));
    }

    @Test
    public void theClockOfThePageIsLeftOutWhereTheStartIsKnown() {
        now.soon(A, List.of(begins(A, "01:29 Brass Band", 30), begins(A, "Evening Concert - 7:30 pm", 40), begins(A, "3:10 to Yuma", 50), begins(A, "20:00", 60)));
        assertEquals("[Brass Band, Evening Concert, to Yuma, 20:00]", now.entries(NOW).stream().map(e -> e.title).collect(Collectors.toList()).toString());
        now.plays(way(B, "01:29 Brass Band", "", 0));
        assertEquals("01:29 Brass Band", now.entries(NOW).get(0).title);
    }

    @Test
    public void theHourSetsTwoApart() {
        assertTrue(same(begins(A, "North - South", 0), begins(B, "North - South", 15)));
        assertFalse(same(begins(A, "North - South", 0), begins(B, "North - South", 120)));
        assertTrue("one does not say", same(begins(A, "North - South", 0), way(B, "North - South", "", 0)));
    }

    @Test
    public void theNameComesFromTheLinkThatSaysWhatPlays() {
        assertEquals("North - South", Title.of(List.of("Football", "North - South", "Link 1"), "Player"));
        assertEquals("Football", Title.topic(List.of("Football", "North - South", "Link 1"), "Player", "Sports"));
        assertEquals("Sports", Title.topic(List.of("North - South", "Link 1"), "Player", "Sports"));
        assertEquals("Eagle Nest", Title.of(List.of("Animals", "Eagle Nest", "HD"), "Eagle Nest live - Example"));
        assertEquals("nobody knows which", "Animals · Server Two", Title.of(List.of("Animals", "Nests", "Server Two"), "Player"));
        assertEquals("Eagle Nest - Example", Title.of(List.of("Link 1"), "Eagle Nest - Example"));
        assertEquals("Football", Title.over(List.of("Football", "Premier League", "North - South"), "Premier League", "Sports", ""));
        assertEquals("Football · Women", Title.over(List.of("North - South"), "Premier League", "Premier League", "Football · Women"));
        assertEquals("", Title.over(List.of("North - South"), "Football", "Football", ""));
        for (String no : new String[]{"Today", "Friday, 25 December", "Live now", "19:00", "", "North - South", "One of those headings that go on for ever and say nothing"}) assertEquals(no, "", Title.topic(List.of("East - West"), "", no));
        for (String yes : new String[]{"Films", "News", "Sport", "Ligue 1", "Фильмы", "映画"}) assertEquals(yes, Title.topic(List.of("East - West"), "", yes));
    }

    @Test
    public void aHeadingInFrontOfALinkThatSaysLittle() {
        assertEquals("[Channel 5, Channels]", java.util.Arrays.toString(Title.apart("Channels · Channel 5", "Channels")));
        assertEquals("[Eagle Nest · Link 1, ]", java.util.Arrays.toString(Title.apart("Eagle Nest · Link 1", "Eagle Nest")));
        assertEquals("[Eagle Nest, Animals]", java.util.Arrays.toString(Title.apart("Eagle Nest", "Animals")));
        assertEquals("[Channel 5, CHANNELS]", java.util.Arrays.toString(Title.apart("LIVE CHANNELS · Channel 5", "LIVE CHANNELS")));
        assertEquals("[Eagle Nest, Live now]", java.util.Arrays.toString(Title.apart("Eagle Nest", "Live now")));
        assertEquals("[Films, ]", java.util.Arrays.toString(Title.apart("Films", "Films")));
    }

    @Test
    public void whatIsShown() {
        assertEquals("North vs South", Title.of("19:00 Watch North vs South live stream HD").text);
        assertEquals("North vs South", Title.of("Premier League: North vs South").text);
        assertEquals("Premier League", Title.of("Premier League: North vs South").topic);
        assertEquals("a time may be a name", "3:10 to Yuma", Title.of("3:10 to Yuma").text);
        assertEquals("Free Solo", Title.of("Free Solo HD").text);
        assertTrue(Title.of("North vs South").match);
        assertFalse("a film and its second name", Title.of("Eagle - The Return").match);
        assertTrue(Title.of("20.45 Eagle - Falcon").match);
        assertEquals("", Title.of(null).text);
        for (String odd : new String[]{" - ", "vs", " vs ", "- -", "a vs b", "… · …", "HD HD HD", "((((((", "North vs"}) Title.of(odd);
        Title.of("x ".repeat(5_000));
    }

    @Test(timeout = 1_000)
    public void aPageMayCallItselfAnything() {
        for (String odd : new String[]{"- ", "·", "-", "live "}) Title.of("x" + odd.repeat(20_000) + "x vs y");
    }

    /** Forty pages with the same matches: the list is put together again with every stream that is found. */
    @Test(timeout = 20_000)
    public void manyPagesTakeNoTime() {
        for (int i = 0; i < 400; i++) now.plays(way("https://p" + i + ".example/", "North - South", i % 3 == 0 ? "Football" : i % 3 == 1 ? "LIVE FOOTBALL" : "Basketball", 0));
        for (int i = 0; i < 50; i++) assertEquals(2, now.entries(NOW).size());
    }

    /** The same with words that have to be compared with those of the others. */
    @Test(timeout = 10_000)
    public void norWithLeaguesAndHeadingsBehindTheNames() {
        for (int i = 0; i < 380; i++) now.plays(way("https://p" + i + ".example/", i % 2 == 0 ? "North vs South | NBX" : "North at South", i % 3 == 0 ? "NBX" : "", 0));
        for (int i = 0; i < 10; i++) {
            now.plays(way("https://p" + i + ".example/", "East vs West", "Premier League", 0));
            assertEquals(2, now.entries(NOW).size());
        }
    }

    /** Every stream that is found asks whether it is hidden or a favorite. */
    @Test(timeout = 10_000)
    public void norWithManyMarks() {
        List<String> marks = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            OnNow other = OnNow.parse(null, NOW);
            other.plays(way(A, "Ash" + i + " vs Birch" + i, "Football", 0));
            now.marks.hide(other.entries(NOW).get(0), 0);
            marks.add("cedar" + i + " / elm" + i + " # football");
        }
        now.marks.addFavourites(marks);
        for (int i = 0; i < 400; i++) now.plays(way("https://p" + i + ".example/", "Oak" + i + " vs Pine" + i, "Football", 0));
        long before = System.nanoTime();
        for (int i = 0; i < 100; i++) now.groups(SAVED, false, "", NOW);
        long each = (System.nanoTime() - before) / 100_000;
        assertTrue(each + " µs", each < 20_000);
    }

    @Test
    public void whatIsKept() {
        now.plays(way(A, "North - South", "Football", 0));
        now.plays(way(B, "The \"Long\" Clip", "", 60_000));
        now.plays(new OnNow.Way(C, null, "Films", "", true, 0, 0, NOW, Set.of(C)));
        now.tried(C, true, NOW);
        now.marks.favourite(now.entries(NOW).get(0), true);
        now.marks.add("Lakers");
        now.marks.hidePage(A, 0);
        assertEquals(now.toJson(), OnNow.parse(now.toJson(), NOW).toJson());
        assertNull(OnNow.parse(now.toJson(), NOW).at(C).from);
        assertEquals("a day later only what is no live stream", 1, OnNow.parse(now.toJson(), NOW + 86_400_000L).ways().size());
        for (String odd : new String[]{"", "{", "[]", "null", "{\"ways\":[1]}", "{\"ways\":[{\"url\":\"x\"}]}", "{\"tried\":3}", "{\"hidden\":[1]}"}) assertTrue(odd, OnNow.parse(odd, NOW).ways().isEmpty());
    }
}
