package com.carsoreo.streamcast.link;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** What the words of a link say about what plays there. Knows no names, only how such words are put together. */
public final class Title {

    /** How much two titles are alike. */
    enum Likeness {
        DIFFERENT,
        /** The same words, but such as many things are called: "Channel 1", "Evening News". */
        SAME_WORDS,
        SAME
    }

    /** Words that name no single thing. */
    private static final Set<String> GENERIC = Set.of("a", "an", "the", "of", "and", "in", "on", "at", "to", "for", "with", "from", "by", "or",
            "live", "stream", "streams", "streaming", "watch", "online", "free", "now", "here", "today", "tonight", "morning", "evening", "night", "daily", "weekly", "new", "latest", "full", "all", "more", "home",
            "link", "links", "server", "source", "mirror", "player", "play", "video", "videos", "hd", "fhd", "uhd", "sd", "4k",
            "channel", "channels", "tv", "radio", "news", "sport", "sports", "show", "shows", "movie", "movies", "film", "films", "music", "weather", "camera", "cam", "webcam",
            "episode", "part", "season", "series", "round", "game", "games", "match", "matches", "event", "events", "league", "cup", "division", "group", "final", "finals", "day", "week", "one", "two");
    /** Not worth a group: they say when, or that there is something. */
    private static final Set<String> NO_TOPIC = Set.of("a", "the", "of", "and", "in", "on", "at", "to", "for", "live", "stream", "streams", "streaming", "watch", "online", "free", "now", "here", "today", "tonight",
            "tomorrow", "yesterday", "latest", "popular", "all", "more", "home", "link", "links", "server", "source", "mirror", "player", "play", "click", "button", "hd", "fhd", "uhd", "sd", "4k", "schedule", "upcoming", "new", "next", "menu", "related", "recommended", "am", "pm", "our", "your", "you", "see", "other", "others",
            "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december",
            "mon", "tue", "wed", "thu", "fri", "sat", "sun", "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "oct", "nov", "dec");
    /** The same names with one of these are another event, or the same one at another time. */
    private static final Pattern SETS_APART = Pattern.compile("w|women|womens|woman|ladies|girls|female|frauen|damen|femenino|femenina|femenil|feminin|feminine|feminines|feminino|femminile|donne|vrouwen|dames"
            + "|u\\d{1,2}|\\d{1,2}u|under|youth|junior|juniors|juvenil|jugend|academy|reserve|reserves|ii|iii|b|amateur|amateurs|legends|esports?|efootball|virtual|simulated|futsal|beach|table|wheelchair|3x3"
            + "|highlights?|replays?|rerun|repeat|classics?|recap|preview|pregame|postgame|press|training|warmup|trailer|singles|doubles|mixed|commentary|audio"
            + "|sevens|7s|studio|draw|interviews?|reaction|analysis|watchalong|fanzone|ceremony");
    /** "Group C", "Serie B": the letter is a name there. */
    private static final Pattern LETTER = Pattern.compile("(?i)(?<!\\p{L})(?:group|pool|gruppe|grupo|groupe|gruppo|poule|serie|league|liga|division|conference)\\s+([a-z])(?![\\p{L}\\p{N}'’])");
    /** What a club may have in front of its name or behind it on one page, and not on another. */
    private static final Set<String> CLUB = Set.of("fc", "cf", "afc", "cfc", "sc", "ac", "sv", "fk", "sk", "bk", "nk", "cd", "ud", "rc", "ssc", "hc", "bc", "kk", "vfb", "vfl", "tsv");
    private static final Pattern TIME = Pattern.compile("(?i)(?<![\\d:.])([01]?\\d|2[0-3])[:.]([0-5]\\d)(?![\\d:.])(?:\\s*([ap])\\.?m\\b\\.?)?(?:\\s*(?:cet|cest|gmt|utc|bst|est|edt|cst|cdt|pst|pdt|et|uk)\\b)?");
    private static final Pattern AGAINST = Pattern.compile("(?i)\\s(?:vs?\\.?|versus|@)\\s|\\s(?-i:x)\\s");
    private static final Pattern DASH = Pattern.compile("\\s[-–—]\\s");
    /** Two sides, or a place, or one name: "Lakers at Celtics" and "Live at Wembley", "Lakers-Celtics" and "Saint-Germain". */
    private static final Pattern AT = Pattern.compile("(?<=\\S)\\sat\\s(?=\\S)"), TIGHT = Pattern.compile("(?<=[\\p{L}\\p{N}.)])(?:[-–—]\\s?|\\s[-–—])(?=[\\p{L}\\p{N}])");
    private static final Pattern BEFORE_NAMES = Pattern.compile("(?i)^(?:[^\\p{L}\\p{N}]+|(?:watch(?: live)?|live ?stream(?:ing)?(?: of)?|live(?=\\s*[:|\\-–—·]))(?![\\p{L}\\p{N}])[\\s:|\\-–—·]*)|^(?-i:LIVE)\\s+(?=.*(?-i:\\p{Ll}))");
    private static final Pattern AFTER_NAMES = Pattern.compile("(?i)[\\s:|,\\-–—·(\\[]+(?:live|streams?|streaming|online|free|f?hd|uhd|sd|[48]k|\\d{3,4}p|now|here|watch|(?:link|server|source|mirror|stream) ?#?\\d{1,2})[)\\]\\s]*$");
    private static final Pattern QUALITY = Pattern.compile("(?i)[\\s|,\\-–—·(\\[]+(?:f?hd|uhd|[48]k|\\d{3,4}p)[)\\]\\s]*$");
    /** Longer than that, it is a sentence with a dash in it. */
    private static final int LONGEST_SIDE = 45, LONGEST_TOPIC = 40;
    /** The title of a page may be as long as it likes; two links together are shorter than this. */
    private static final int LONGEST = 300;
    private static final int ENOUGH_WORDS = 3;
    /** Names of so few letters are short for many things. Without small signs for the vowels, as in Hebrew, or with signs for whole syllables, two are as many as four. */
    private static final int BRIEF = 3;

    /** To show: without the time and the "Watch" around the names of a match. */
    public final String text;
    /** The league in "League: North vs South" or "North vs South | League", or empty. */
    public final String topic;
    /** The leagues, groups and the like in front of the names and behind them, but for whole sentences. */
    final String belongs;
    /** Everything that stands around the names, without {@link #behind}. */
    final String around;
    /** Two against each other. A dash alone may also stand between a film and its second name, so there it takes a time as well. */
    public final boolean match;
    /** The two sides as they are written, or empty. */
    public final List<String> teams;
    /** When it begins, in minutes of the day, where it was written next to a match; else -1. */
    final int time;
    /** There are two sides. */
    final boolean certain;
    /** There are when it is about sport. */
    final boolean at;
    /** What stands behind the names and is no league: "Court 2". Its words, those that tell something, and as a heading. */
    final List<String> behind;
    final Set<String> behindTelling;
    final String behindKey;
    /** Both names are so short that they may be anybody: "LA - NY". */
    final boolean brief;
    /** The two names in the order of the alphabet, also when it is not certain that there are two; else empty. */
    private final String sides;
    /** What is left out of a side: "fc" by "barcelona". */
    private final Map<String, String> clubs;
    /** All words. */
    private final String plain;
    /** What {@link #key} was in version 1.2; favorites are still known by it. */
    private final String formerKey;
    /** It names one thing: two sides, or words enough; and whether it did for version 1.2. */
    private final boolean says, formerlySaid;

    /** Of what is no match, or may be none. @param maybe the sides it would have, or null */
    private Title(String text, Title maybe) {
        this.text = text;
        topic = belongs = around = behindKey = "";
        behind = List.of();
        behindTelling = Set.of();
        match = certain = brief = false;
        time = -1;
        at = maybe != null && maybe.at;
        teams = at ? maybe.teams : List.of();
        sides = maybe == null ? "" : maybe.sides;
        clubs = maybe == null ? Map.of() : maybe.clubs;
        plain = formerKey = String.join(" ", words(text));
        says = formerlySaid = telling(plain).size() >= ENOUGH_WORDS;
    }

    private Title(String text, String topic, String belongs, String around, boolean match, int time, String left, String right, boolean at, String behind, String formerKey) {
        this.text = text;
        this.topic = isTopic(topic) ? topic : "";
        this.belongs = belongs;
        this.around = around;
        this.match = match;
        certain = true;
        this.at = at;
        this.time = time;
        this.behind = words(behind);
        behindTelling = telling(behind);
        behindKey = topicKey(behind);
        teams = List.of(left.trim(), right.trim());
        String[] a = club(words(left)), b = club(words(right));
        boolean one = a[0].equals(b[0]);          // two clubs of one town
        clubs = one ? Map.of() : Map.of(a[0], a[1], b[0], b[1]);
        sides = one ? sides(left, right) : String.join(" / ", new TreeSet<>(List.of(a[0], b[0])));
        plain = String.join(" ", words(text));
        brief = Stream.of(sides.split(" / ")).allMatch(side -> side.codePoints().filter(Character::isLetterOrDigit).map(sign -> sign < 0x590 ? 1 : 2).sum() <= BRIEF);
        this.formerKey = formerKey != null ? formerKey : sides(left, right);
        says = true;
        formerlySaid = formerKey == null || telling(formerKey).size() >= ENOUGH_WORDS;
    }

    private static String sides(String left, String right) {
        return String.join(" / ", new TreeSet<>(Set.copyOf(List.of(String.join(" ", words(left)), String.join(" ", words(right))))));
    }

    /** @return the name, and what a club has around it: "barcelona" and "fc" */
    private static String[] club(List<String> words) {
        int from = words.size() > 2 && words.get(0).equals("1") && CLUB.contains(words.get(1)) ? 2 : CLUB.contains(words.get(0)) ? 1 : 0, to = words.size();
        if (to - from > 1 && CLUB.contains(words.get(to - 1))) to--;
        String name = String.join(" ", words.subList(from, to));
        if (telling(name).isEmpty()) return new String[]{String.join(" ", words), ""};
        List<String> rest = new ArrayList<>(words.subList(0, from));
        rest.addAll(words.subList(to, words.size()));
        rest.remove("1");
        return new String[]{name, String.join(" ", rest)};
    }

    /** "FC Barcelona" is "barcelona", for pages that leave the letters out. */
    static String withoutClub(String name) {
        List<String> words = words(name);
        return words.isEmpty() ? "" : club(words)[0];
    }

    public static Title of(String said) {
        String whole = said == null ? "" : said.replaceAll("[\\s\\u00a0]+", " ").trim();
        if (whole.length() > LONGEST) whole = whole.substring(0, LONGEST).trim();
        Title sure = pair(whole, false), maybe = sure != null ? null : pair(whole, true);
        if (sure != null) return sure;
        String before;
        do {
            before = whole;
            whole = QUALITY.matcher(whole).replaceFirst("");
        } while (!whole.equals(before));
        // With a time or a league next to it, "North at South" is no concert.
        boolean match = maybe != null && maybe.at && (maybe.time >= 0 || Sport.isCompetition(maybe.around));
        return match ? new Title(maybe.text, maybe.topic, maybe.belongs, maybe.around, true, maybe.time, maybe.teams.get(0), maybe.teams.get(1), true, String.join(" ", maybe.behind), String.join(" ", words(whole))) : new Title(whole, maybe);
    }

    /** @param loose also where two sides are only one way to read it @return null when it is not two against each other */
    private static Title pair(String whole, boolean loose) {
        int time = -1;
        String rest = whole;
        Matcher at = TIME.matcher(whole);
        while (at.find()) {
            // In the middle it may be part of a name.
            if (at.start() > 1 && at.end() < whole.length() - 1) continue;
            time = Integer.parseInt(at.group(1)) % (at.group(3) == null ? 24 : 12) * 60 + Integer.parseInt(at.group(2)) + ("p".equalsIgnoreCase(at.group(3)) ? 720 : 0);
            rest = whole.substring(0, at.start()) + whole.substring(at.end());
            break;
        }
        for (String before = null; !rest.equals(before); ) {
            before = rest;
            rest = AFTER_NAMES.matcher(BEFORE_NAMES.matcher(rest).replaceFirst("")).replaceFirst("").trim();
        }
        boolean strong = false;          // a dash may be a part of what stands around the names
        Matcher between = null;
        for (Pattern one : loose ? new Pattern[]{AT, TIGHT} : new Pattern[]{AGAINST, DASH}) {
            between = one.matcher(rest);
            strong = one == AGAINST || one == AT;
            if (between.find()) break;
            between = null;
        }
        if (between == null) return null;
        int end = between.end();
        String left = rest.substring(0, between.start()), right = rest.substring(end);
        if (between.find()) return null;          // three names, or two matches: nobody knows which belong together
        int cut = lastEnd(left, strong ? "\\s[-–—|·]\\s|[:|]\\s" : "\\s[|·]\\s|[:|]\\s");
        String around = cut < 0 ? "" : left.substring(0, cut).replaceAll("[\\s:|·\\-–—]+$", ""), topic = around, belongs = isTopic(around) ? around : "";
        if (cut >= 0) left = left.substring(cut);
        String text = rest.substring(Math.max(0, cut)).trim(), behind = "";
        Matcher further = Pattern.compile(strong ? "\\s?[|(\\[,]\\s?|\\s[-–—·]\\s" : "\\s?[|(\\[,]\\s?|\\s·\\s").matcher(right);
        if (further.find()) {
            behind = right.substring(further.end()).replaceAll("[\\s)\\]]+$", "");
            right = right.substring(0, further.start());
            boolean league = Sport.isCompetition(behind), group = LETTER.matcher(behind).matches();
            if (league || group || onlySetsApart(behind)) {
                // It says what they belong to, as if it stood in front of them.
                if (league) text = rest.substring(Math.max(0, cut), end + further.start()).trim();
                if (league && !isTopic(topic)) topic = behind;
                if (league || group) belongs = belongs + " · " + behind;
                around = around + " · " + behind;
                behind = "";
            }
        }
        if (!isName(left) || !isName(right) || sides(left, right).indexOf('/') < 0) return null;
        if (loose && !(isCapital(left) && isCapital(right))) return null;
        return new Title(text, topic, belongs, around, strong || time >= 0, time, left, right, loose && strong, behind, null);
    }

    /** "19:00 Brass Band" is "Brass Band". */
    static String withoutTime(String text) {
        for (Matcher at = TIME.matcher(text); at.find(); ) {
            String rest = (at.start() == 0 ? text.substring(at.end()) : at.end() == text.length() ? text.substring(0, at.start()) : "").replaceAll("^[\\s:|,·\\-–—]+|[\\s:|,·\\-–—]+$", "");
            if (!telling(rest).isEmpty()) return rest;
        }
        return text;
    }

    /** "Women", "U19 Highlights". */
    private static boolean onlySetsApart(String text) {
        List<String> words = words(text);
        words.removeIf(word -> word.equals("s"));
        Set<String> apart = settingApart(words);
        return !apart.isEmpty() && words.stream().allMatch(word -> apart.contains(word) || GENERIC.contains(word));
    }

    /** Where a script knows capitals, a name begins with one. */
    private static boolean isCapital(String name) {
        return !name.isEmpty() && !Character.isLowerCase(name.codePointAt(0));
    }

    private static int lastEnd(String text, String what) {
        int end = -1;
        for (Matcher m = Pattern.compile(what).matcher(text); m.find(); ) end = m.end();
        return end;
    }

    private static boolean isName(String side) {
        return side.length() <= LONGEST_SIDE && !telling(side).isEmpty();
    }

    /** In small letters, without accents and signs. In Hindi or Japanese such a mark makes another word, so there it stays. "U-19" and "U19s" are "u19". */
    static List<String> words(String text) {
        List<String> words = new ArrayList<>();
        for (String word : Normalizer.normalize(text, Normalizer.Form.NFKD).replaceAll("[\\p{M}&&[\\u0300-\\u06ff\\u20d0-\\u20ff\\ufe00-\\ufe0f]]", "").toLowerCase(Locale.ROOT)
                .replaceAll("(?<![\\p{L}\\p{N}])u[\\s.\\-]?(\\d{1,2})s?(?![\\p{L}\\p{N}])", "u$1").split("[^\\p{L}\\p{N}\\p{M}]+")) if (!word.isEmpty()) words.add(word);
        return words;
    }

    /** Those that may name something. */
    static Set<String> telling(String text) {
        Set<String> some = new TreeSet<>(words(text));
        some.removeIf(word -> GENERIC.contains(word) || word.length() < 2 && word.charAt(0) < 0x2e80 || !word.matches(".*\\p{L}.*"));          // in Chinese, one sign may be a name
        return some;
    }

    /** The B of "Group B" is no second team. */
    static Set<String> settingApart(String text) {
        return settingApart(words(LETTER.matcher(text).replaceAll(" ")));
    }

    static Set<String> settingApart(Collection<String> words) {
        Set<String> some = new TreeSet<>(words);
        some.removeIf(word -> !SETS_APART.matcher(word).matches());
        return some;
    }

    /** Whether there is a name in it, and not only "Watch" or "Friday". */
    public static boolean saysSomething(String text) {
        return !topicKey(text).isEmpty() && !telling(text).isEmpty();
    }

    /** Those of a round, a court, and the letters of a group. "2nd" is "2". */
    static Set<String> numbers(String text) {
        Set<String> some = new TreeSet<>();
        for (String word : words(text)) if (word.matches("\\d+(st|nd|rd|th)?")) some.add(word.replaceAll("\\D", ""));
        for (Matcher m = LETTER.matcher(text); m.find(); ) some.add(m.group(1).toLowerCase(Locale.ROOT));
        return some;
    }

    /** Whether a heading is one that several things can stand under. */
    static boolean isTopic(String text) {
        return text.length() <= LONGEST_TOPIC && !topicKey(text).isEmpty();
    }

    /** "Live Football" and "FOOTBALL" are one. */
    static String topicKey(String text) {
        List<String> words = words(text);
        words.removeIf(word -> NO_TOPIC.contains(word) || !word.matches(".*\\p{L}.*") || word.matches("\\d+(st|nd|rd|th|am|pm)"));
        return String.join(" ", words);
    }

    /**
     * By the words alone. Those in a side, or in the title of something that is no match, have to be the same and in the same order. When one
     * of the two surely is a match with the same sides, the other is it too.
     *
     * @param certain whether a page is sure of these two sides
     */
    Likeness likeness(Title other, boolean certain) {
        if (certain) return sides.equals(other.sides) && clubsFit(other) ? Likeness.SAME : Likeness.DIFFERENT;
        return plain.isEmpty() || !plain.equals(other.plain) ? Likeness.DIFFERENT : says() ? Likeness.SAME : Likeness.SAME_WORDS;
    }

    /** "Barcelona" may be "FC Barcelona"; "FC" and "SC" of one town are two clubs. */
    private boolean clubsFit(Title other) {
        return clubs.entrySet().stream().allMatch(one -> {
            String here = one.getValue(), there = other.clubs.getOrDefault(one.getKey(), "");
            return here.isEmpty() || there.isEmpty() || here.equals(there);
        });
    }

    boolean says() {
        return says;
    }

    /** What it is known by. */
    String key() {
        return certain ? sides : plain;
    }

    String sides() {
        return sides;
    }

    String formerKey() {
        return formerKey;
    }

    boolean formerlySaid() {
        return formerlySaid;
    }

    /**
     * Of the links on the way to a stream, those words that say what plays: the last with two sides; else the last one that the page with
     * the stream has in its own title; else the first and the last together.
     *
     * @param way  the words of the links, from the saved page on
     * @param page the title of the page with the stream, may be empty
     */
    public static String of(List<String> way, String page) {
        int at = said(way, page);
        if (at >= 0) return way.get(at);
        String first = way.get(0), last = way.get(way.size() - 1);
        if (way.size() > 1 && !first.equals(last)) return first + " · " + last;
        return telling(first).isEmpty() && !telling(page).isEmpty() ? page : first;
    }

    private static int said(List<String> way, String page) {
        for (int i = way.size() - 1; i >= 0; i--) if (of(way.get(i)).match) return i;
        for (int i = way.size() - 1; i >= 0; i--) if (of(way.get(i)).certain) return i;
        Set<String> there = telling(page);
        for (int i = way.size() - 1; i >= 0; i--) if (!telling(way.get(i)).isEmpty() && there.containsAll(telling(way.get(i)))) return i;
        return -1;
    }

    /** What it belongs to: the link before the one that names it, else the heading above the first. Empty when neither says something. */
    public static String topic(List<String> way, String page, String heading) {
        for (int i = said(way, page) - 1; i >= 0; i--) if (isTopic(way.get(i)) && !of(way.get(i)).certain) return way.get(i);
        return heading != null && isTopic(heading) && !of(heading).certain ? heading : "";
    }

    /** What the first links on the way, and the headings above them, say about the sport, or women and juniors; else empty. */
    public static String over(List<String> way, String topic, String heading, String over) {
        List<String> all = new ArrayList<>(way.subList(0, way.size() - 1));
        Collections.reverse(all);
        all.addAll(List.of(heading, over));
        return telling(all, topic);
    }

    /** Those of these headings that name a sport or set something apart, in one line. */
    static String telling(List<String> headings, String but) {
        List<String> some = new ArrayList<>();
        for (String one : headings) if (!one.equals(but) && !some.contains(one) && !of(one).certain && (!Sport.in(one).isEmpty() || !settingApart(one).isEmpty())) some.add(one);
        return String.join(" · ", some);
    }

    /**
     * A link that says little is given together with its heading: "Channels · Channel 5". There the heading is the topic and the rest the name;
     * in "Eagle Nest · Link 1" the heading is the name.
     *
     * @return the name and the topic
     */
    public static String[] apart(String name, String topic) {
        String later = topic.replaceFirst("(?i)^live\\s+", ""), shown = isTopic(later) ? later : topic;          // that it is live is said anyway
        if (topic.isEmpty() || !name.startsWith(topic + " · ")) return new String[]{name, name.equals(topic) ? "" : shown};
        String rest = name.substring(topic.length() + 3);
        return topicKey(rest).isEmpty() ? new String[]{name, ""} : new String[]{rest, shown};
    }
}
