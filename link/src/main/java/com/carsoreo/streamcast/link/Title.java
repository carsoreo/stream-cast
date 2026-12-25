package com.carsoreo.streamcast.link;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
            + "|highlights?|replays?|rerun|repeat|classics?|recap|preview|pregame|postgame|press|training|warmup|trailer|singles|doubles|mixed|commentary|audio");
    /** Those that have the same clubs, schools or countries. */
    private static final Pattern SPORT = Pattern.compile("football|futbol|futebol|fussball|fußball|calcio|voetbal|soccer|basketball|basket|baloncesto|basquete|baseball|beisbol|softball|hockey|handball|balonmano"
            + "|volleyball|voleibol|rugby|cricket|tennis|tenis|badminton|lacrosse|netball|polo|wrestling");
    private static final Pattern TIME = Pattern.compile("(?i)(?<![\\d:.])([01]?\\d|2[0-3])[:.]([0-5]\\d)(?![\\d:.])(?:\\s*([ap])\\.?m\\b\\.?)?(?:\\s*(?:cet|cest|gmt|utc|bst|est|edt|cst|cdt|pst|pdt|et|uk)\\b)?");
    private static final Pattern AGAINST = Pattern.compile("(?i)\\s(?:vs?\\.?|versus|@)\\s|\\s(?-i:x)\\s");
    private static final Pattern DASH = Pattern.compile("\\s[-–—]\\s");
    private static final Pattern BEFORE_NAMES = Pattern.compile("(?i)^(?:[^\\p{L}\\p{N}]+|(?:watch(?: live)?|live ?stream(?:ing)?(?: of)?|live(?=\\s*[:|\\-–—·]))(?![\\p{L}\\p{N}])[\\s:|\\-–—·]*)|^(?-i:LIVE)\\s+(?=.*(?-i:\\p{Ll}))");
    private static final Pattern AFTER_NAMES = Pattern.compile("(?i)[\\s:|,\\-–—·(\\[]+(?:live|streams?|streaming|online|free|f?hd|uhd|sd|[48]k|\\d{3,4}p|now|here|watch|(?:link|server|source|mirror|stream) ?#?\\d{1,2})[)\\]\\s]*$");
    private static final Pattern QUALITY = Pattern.compile("(?i)[\\s|,\\-–—·(\\[]+(?:f?hd|uhd|[48]k|\\d{3,4}p)[)\\]\\s]*$");
    /** Longer than that, it is a sentence with a dash in it. */
    private static final int LONGEST_SIDE = 45, LONGEST_TOPIC = 40;
    /** The title of a page may be as long as it likes; two links together are shorter than this. */
    private static final int LONGEST = 300;
    private static final int ENOUGH_WORDS = 3;

    /** To show: without the time and the "Watch" around the names of a match. */
    public final String text;
    /** The league in "League: North vs South", or empty. */
    public final String topic;
    /** All that stands before the names, also when it is too long to be a topic. */
    final String before;
    /** Two against each other. A dash alone may also stand between a film and its second name, so there it takes a time as well. */
    public final boolean match;
    /** The two sides as they are written, or empty. */
    public final List<String> teams;
    /** When it begins, in minutes of the day, where it was written next to a match; else -1. */
    final int time;
    /** Of the two sides in either order, or of the whole. */
    private final String key;
    /** It names one thing: two sides, or words enough. */
    private final boolean says;
    private final boolean sides;
    /** What stands behind the names: "Court 2", "Highlights". */
    final Set<String> behind;

    private Title(String text, String before, boolean match, int time, Collection<String> names, List<String> teams, Set<String> behind) {
        this.text = text;
        this.before = before;
        topic = isTopic(before) ? before : "";
        this.match = match;
        this.time = time;
        this.teams = teams;
        sides = !teams.isEmpty();
        key = String.join(" / ", names);
        says = sides || telling(key).size() >= ENOUGH_WORDS;
        this.behind = behind;
    }

    public static Title of(String said) {
        String whole = said == null ? "" : said.replaceAll("[\\s\\u00a0]+", " ").trim();
        if (whole.length() > LONGEST) whole = whole.substring(0, LONGEST).trim();
        Title pair = pair(whole);
        if (pair != null) return pair;
        String before;
        do {
            before = whole;
            whole = QUALITY.matcher(whole).replaceFirst("");
        } while (!whole.equals(before));
        return new Title(whole, "", false, -1, List.of(String.join(" ", words(whole))), List.of(), Set.of());
    }

    /** Null when it is not two against each other. */
    private static Title pair(String whole) {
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
        Matcher between = AGAINST.matcher(rest);
        boolean against = between.find();
        if (!against) {
            between = DASH.matcher(rest);
            if (!between.find()) return null;
        }
        String left = rest.substring(0, between.start()), right = rest.substring(between.end());
        if (between.find()) return null;          // three names, or two matches: nobody knows which belong together
        int cut = lastEnd(left, against ? "\\s[-–—|·]\\s|[:|]\\s" : "\\s[|·]\\s|[:|]\\s");
        String topic = cut < 0 ? "" : left.substring(0, cut).replaceAll("[\\s:|·\\-–—]+$", "");
        if (cut >= 0) left = left.substring(cut);
        Matcher further = Pattern.compile(against ? "\\s?[|(\\[,]\\s?|\\s[-–—·]\\s" : "\\s?[|(\\[,]\\s?|\\s·\\s").matcher(right);
        Set<String> behind = Set.of();
        if (further.find()) {
            behind = new TreeSet<>(words(right.substring(further.start())));
            right = right.substring(0, further.start());
        }
        if (!isName(left) || !isName(right)) return null;
        String text = rest.substring(cut < 0 ? 0 : cut).trim();
        TreeSet<String> names = new TreeSet<>(List.of(String.join(" ", words(left)), String.join(" ", words(right))));
        return names.size() < 2 ? null : new Title(text, topic, against || time >= 0, time, names, List.of(left.trim(), right.trim()), behind);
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

    static Set<String> settingApart(Collection<String> words) {
        Set<String> some = new TreeSet<>(words);
        some.removeIf(word -> !SETS_APART.matcher(word).matches());
        return some;
    }

    /** Whether there is a name in it, and not only "Watch" or "Friday". */
    public static boolean saysSomething(String text) {
        return !topicKey(text).isEmpty() && !telling(text).isEmpty();
    }

    /** "College Football" and "College Basketball". */
    static boolean otherSport(Set<String> a, Set<String> b) {
        return a.stream().anyMatch(word -> !b.contains(word) && SPORT.matcher(word).matches()) && b.stream().anyMatch(word -> !a.contains(word) && SPORT.matcher(word).matches());
    }

    static Set<String> numbers(Collection<String> words) {
        Set<String> some = new TreeSet<>(words);
        some.removeIf(word -> !word.matches("\\d+"));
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

    /** By the words alone. Those in a side, or in the title of something that is no match, have to be the same and in the same order. */
    Likeness likeness(Title other) {
        if (sides != other.sides || key.isEmpty() || !key.equals(other.key)) return Likeness.DIFFERENT;
        return says ? Likeness.SAME : Likeness.SAME_WORDS;
    }

    boolean says() {
        return says;
    }

    String key() {
        return key;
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
        for (int i = way.size() - 1; i >= 0; i--) if (of(way.get(i)).sides) return i;
        Set<String> there = telling(page);
        for (int i = way.size() - 1; i >= 0; i--) if (!telling(way.get(i)).isEmpty() && there.containsAll(telling(way.get(i)))) return i;
        return -1;
    }

    /** What it belongs to: the link before the one that names it, else the heading above the first. Empty when neither says something. */
    public static String topic(List<String> way, String page, String heading) {
        for (int i = said(way, page) - 1; i >= 0; i--) if (isTopic(way.get(i)) && !of(way.get(i)).sides) return way.get(i);
        return heading != null && isTopic(heading) && !of(heading).sides ? heading : "";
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
