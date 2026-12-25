package com.carsoreo.streamcast.link;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What plays on all saved pages: which streams, which of them are the same thing, and what belongs together. Holds addresses of pages, none
 * of streams, and no cookies, so it can be kept. Not for several threads.
 */
public final class OnNow {

    /** One page with a stream. */
    public static final class Way {
        public final String url;
        /** The page that led there, or null for a saved page itself. */
        public final String from;
        /** What the links on the way said, see {@link Title#of(List, String)}. */
        public final String name;
        /** What it belongs to, in the words of the site; may be empty. */
        public final String topic;
        public final boolean live;
        /** Lines of the best picture, 0 when not known. */
        public final int height;
        /** How long it is in milliseconds, 0 for a live one and when not known. */
        public final long ms;
        /** When it was last seen to play. */
        public final long seen;
        /** When a page says it begins; 0 when none does. */
        public final long starts;
        /** The saved pages it was found from. */
        public final Set<String> pages;
        final Title title;
        /** Of what stands around the title: whether it is women's or juniors', which round, which sport. */
        private final Set<String> apart, numbers, telling;

        public Way(String url, String from, String name, String topic, boolean live, int height, long ms, long seen, Collection<String> pages) {
            this(url, from, name, topic, live, height, ms, seen, 0, pages, null);
        }

        /** @param before one with the same words, or null: to take them apart takes a while */
        private Way(String url, String from, String name, String topic, boolean live, int height, long ms, long seen, long starts, Collection<String> pages, Way before) {
            this.url = url;
            this.from = from;
            this.name = name;
            title = before != null ? before.title : Title.of(name);
            String about = topic + " " + title.topic;
            apart = before != null ? before.apart : Title.settingApart(Title.words(topic + " " + title.before));
            numbers = before != null ? before.numbers : Title.numbers(Title.words(about));
            telling = before != null ? before.telling : Title.telling(about);
            this.topic = topic;
            this.live = live;
            this.height = height;
            this.ms = ms;
            this.seen = seen;
            this.starts = starts;
            this.pages = Collections.unmodifiableSet(new LinkedHashSet<>(pages));
        }

        /** The same page, looked at again. */
        public Way seen(boolean live, int height, long ms, long now) {
            return new Way(url, from, name, topic, live, height, ms, now, starts, pages, this);
        }

        public Way starting(long starts) {
            return new Way(url, from, name, topic, live, height, ms, seen, starts, pages, this);
        }

        private Way with(Collection<String> pages) {
            return new Way(url, from, name, topic, live, height, ms, seen, starts, pages, this);
        }

        /** The site's heading, or else the one inside the title. */
        String belongsTo() {
            return title.topic.isEmpty() ? topic : title.topic;
        }
    }

    /** One thing that plays, or will, with all the ways to it. */
    public static final class Entry {
        /** Stays the same for as long as it is listed. */
        public final String id;
        public final String title;
        public final String topic;
        public final boolean match, favourite;
        /** The two sides as they are written, or empty. */
        public final List<String> teams;
        /** Those of {@link Marks#words} that make it one. */
        public final List<String> words;
        /** It does not play yet. */
        public final boolean soon;
        /** The best first. */
        public final List<Way> ways;
        final String key;
        private final String order;

        private Entry(List<Way> found, List<Way> ways, boolean soon, Marks marks) {
            Way first = found.get(0);
            id = first.url;
            title = first.title.text;
            order = inOrder(title);
            key = Marks.key(first.title.key(), first.title.says(), first.url);
            match = found.stream().anyMatch(way -> way.title.match);
            teams = first.title.teams;
            String belongs = "";
            for (Way way : found) if (belongs.isEmpty()) belongs = way.belongsTo();
            topic = belongs;
            this.ways = ways;
            this.soon = soon;
            Set<String> names = new LinkedHashSet<>(List.of(title, topic));
            for (Way way : found) names.add(way.name);
            words = marks.wordsIn(names);
            favourite = marks.isFavourite(this);
        }

        /** Marked itself, or by a word. */
        public boolean first() {
            return favourite || !words.isEmpty();
        }

        public boolean live() {
            return ways.get(0).live;
        }

        public long seen() {
            long last = 0;
            for (Way way : ways) last = Math.max(last, way.seen);
            return last;
        }

        /** When it begins, as the first page says that says so; 0 when none does. */
        public long starts() {
            for (Way way : ways) if (way.starts > 0) return way.starts;
            return 0;
        }

        public int height() {
            int most = 0;
            for (Way way : ways) most = Math.max(most, way.height);
            return most;
        }

        public Set<String> pages() {
            Set<String> pages = new LinkedHashSet<>();
            for (Way way : ways) pages.addAll(way.pages);
            return pages;
        }
    }

    public enum Kind { FAVOURITES, TOPIC, PAGE, MATCHES, CHANNELS, LIVE, VIDEOS, SOON }

    public static final class Group {
        public final Kind kind;
        /** The words of the site for a TOPIC, the address for a PAGE, else empty. */
        public String name;
        public final List<Entry> entries = new ArrayList<>();

        private Group(Kind kind, String name) {
            this.kind = kind;
            this.name = name;
        }
    }

    private static final int MOST_WAYS = 400;
    private static final int MOST_TRIED = 200;
    private static final long LIVE_KEPT_MS = 12 * 3_600_000L, VIDEO_KEPT_MS = 7 * 86_400_000L;
    /** So long one that failed is tried after the others. */
    private static final long FAILED_MS = 6 * 3_600_000L;
    /** Sites round it differently. */
    private static final long SAME_LENGTH_MS = 2_000;
    /** By then a failure may be forgotten. */
    private static final long ENTRIES_MS = 60_000;
    private static final int TIME_ZONE_STEP = 15;
    /** What begins later than that is not soon. */
    private static final long SOON_MS = 12 * 3_600_000L;
    /** Sites round it, or count from before the kick-off. */
    private static final long SAME_START_MS = 30 * 60_000;
    private static final Set<String> CHANNEL_WORDS = Set.of("tv", "channel", "channels", "kanal", "canal", "radio", "news");

    private final Map<String, Way> ways = new LinkedHashMap<>();
    /** By page and by site: when it last worked on the TV, or with a minus, when it failed. */
    private final Map<String, Long> tried = new LinkedHashMap<>();
    /** Pages that say when something begins there, and where nothing plays yet. */
    private final Map<String, Way> soon = new LinkedHashMap<>();
    public final Marks marks = new Marks(() -> entries = null);
    /** Put together from the ways, until one changes. */
    private List<Entry> entries;
    private long entriesAt;

    /** Empty when there is nothing, or nothing that can be read. Leaves out what is too old to be worth a look. */
    public static OnNow parse(String json, long now) {
        OnNow kept = new OnNow();
        try {
            JSONObject all = new JSONObject(json == null ? "{}" : json);
            kept.marks.read(all, now);
            JSONObject tried = all.optJSONObject("tried");
            if (tried != null) for (Iterator<String> keys = tried.keys(); keys.hasNext(); ) {
                String key = keys.next();
                kept.tried.put(key, tried.getLong(key));
            }
            for (Way way : read(all.optJSONArray("ways"))) if (now - way.seen < (way.live ? LIVE_KEPT_MS : VIDEO_KEPT_MS)) kept.ways.put(way.url, way);
            for (Way way : read(all.optJSONArray("soon"))) if (way.starts > now) kept.soon.put(way.url, way);
        } catch (JSONException e) {
            // What could be read so far.
        }
        return kept;
    }

    private static List<Way> read(JSONArray all) {
        List<Way> ways = new ArrayList<>();
        try {
            for (int i = 0; all != null && i < all.length(); i++) {
                JSONObject one = all.getJSONObject(i);
                Set<String> pages = new LinkedHashSet<>();
                for (int j = 0; j < one.getJSONArray("pages").length(); j++) pages.add(one.getJSONArray("pages").getString(j));
                Way way = new Way(one.getString("url"), one.has("from") ? one.getString("from") : null, one.getString("name"), one.optString("topic"), one.getBoolean("live"), one.optInt("height"),
                        one.optLong("ms"), one.getLong("seen"), pages);
                if (Urls.isWeb(way.url)) ways.add(way.starting(one.optLong("starts")));
            }
        } catch (JSONException e) {
            // What could be read so far.
        }
        return ways;
    }

    public String toJson() {
        JSONObject all = new JSONObject().put("ways", write(ways.values())).put("soon", write(soon.values())).put("tried", new JSONObject(tried));
        marks.write(all);
        return all.toString();
    }

    private static JSONArray write(Collection<Way> ways) {
        JSONArray all = new JSONArray();
        for (Way way : ways) {
            JSONObject one = new JSONObject().put("url", way.url).put("from", way.from).put("name", way.name).put("topic", way.topic).put("live", way.live).put("height", way.height).put("ms", way.ms)
                    .put("seen", way.seen).put("pages", new JSONArray(way.pages));
            all.put(way.starts > 0 ? one.put("starts", way.starts) : one);
        }
        return all;
    }

    public List<Way> ways() {
        return new ArrayList<>(ways.values());
    }

    /** Null when nothing is known to play there. */
    public Way at(String url) {
        return ways.get(url);
    }

    /** It plays. The page may be known already, from another saved page. */
    public void plays(Way way) {
        if (!ways.containsKey(way.url) && ways.size() >= MOST_WAYS) return;
        put(ways, way);
        soon.remove(way.url);
    }

    /** What this saved page says will begin; what it said before is forgotten. */
    public void soon(String page, Collection<Way> all) {
        for (Way way : new ArrayList<>(soon.values())) without(soon, way.url, page);
        for (Way way : all) if (!ways.containsKey(way.url) && (soon.size() < MOST_WAYS || soon.containsKey(way.url))) put(soon, way);
        entries = null;
    }

    /** When something is said to begin there, or 0. */
    public long startsAt(String url) {
        return soon.containsKey(url) ? soon.get(url).starts : 0;
    }

    private void put(Map<String, Way> ways, Way way) {
        Way before = ways.get(way.url);
        if (before != null) {
            Set<String> pages = new LinkedHashSet<>(before.pages);
            pages.addAll(way.pages);
            // The link that names it: from another page it may only say "Watch".
            boolean better = before.pages.equals(way.pages) || way.title.says() || !before.title.says();
            long starts = way.starts > 0 || before.pages.equals(way.pages) ? way.starts : before.starts;
            way = (better ? way : before.seen(way.live, way.height, way.ms, way.seen)).with(pages).starting(starts);
        }
        ways.put(way.url, way);
        entries = null;
    }

    /** Nothing plays there any more. */
    public void gone(String url) {
        if (ways.remove(url) != null) entries = null;
    }

    /** The saved page no longer leads there. */
    public void gone(String url, String page) {
        without(ways, url, page);
    }

    private void without(Map<String, Way> ways, String url, String page) {
        Way way = ways.get(url);
        if (way == null || !way.pages.contains(page)) return;
        Set<String> pages = new LinkedHashSet<>(way.pages);
        pages.remove(page);
        entries = null;
        if (pages.isEmpty()) ways.remove(url);
        else ways.put(url, way.with(pages));
    }

    /** Pages that are no longer saved, or hidden, take what was found there with them. */
    public void only(Saved saved, long now) {
        Set<String> pages = new LinkedHashSet<>(), shown = new LinkedHashSet<>();
        for (Saved.Page page : saved.pages) pages.add(page.url);
        marks.only(pages);
        for (Saved.Page page : marks.shown(saved, now)) shown.add(page.url);
        for (Map<String, Way> some : List.of(ways, soon)) {
            for (Way way : new ArrayList<>(some.values())) for (String page : way.pages) if (!shown.contains(page)) without(some, way.url, page);
        }
    }

    /** What became of it on the TV. */
    public void tried(String url, boolean worked, long now) {
        entries = null;
        for (String key : new String[]{url, Urls.host(url)}) {
            tried.remove(key);
            tried.put(key, worked ? now : -now);
        }
        Iterator<String> oldest = tried.keySet().iterator();
        while (tried.size() > MOST_TRIED) {
            oldest.next();
            oldest.remove();
        }
    }

    /**
     * Whether two pages play the same thing. Everything they say has to fit; when in doubt, no: two entries for one thing are a small nuisance,
     * one entry for two things is wrong.
     */
    static boolean same(Way a, Way b) {
        Title.Likeness words = a.title.likeness(b.title);
        if (words == Title.Likeness.DIFFERENT || a.live != b.live) return false;
        // Two videos of one name are the same when they are equally long. With words that say little, only then.
        boolean lengths = a.ms > 0 && b.ms > 0, equal = lengths && Math.abs(a.ms - b.ms) <= SAME_LENGTH_MS;
        if (lengths && !equal) return false;
        if (a.starts > 0 && b.starts > 0 && Math.abs(a.starts - b.starts) > SAME_START_MS) return false;
        if (words == Title.Likeness.SAME_WORDS && !(equal && Title.telling(a.title.key()).size() > 1)) return false;
        // Women and men, first and second team, the match and its highlights.
        if (!a.apart.equals(b.apart) || !a.title.behind.equals(b.title.behind)) return false;
        if (!a.numbers.isEmpty() && !b.numbers.isEmpty() && !a.numbers.equals(b.numbers)) return false;
        // Two clubs may meet in two sports on one evening. One site has its reasons for two headings.
        if (!a.topic.equals(b.topic) && !Collections.disjoint(a.pages, b.pages) && !Title.topicKey(a.topic).equals(Title.topicKey(b.topic))) return false;
        if (!a.telling.isEmpty() && !b.telling.isEmpty() && (Collections.disjoint(a.telling, b.telling) || Title.otherSport(a.telling, b.telling))) return false;
        if (a.title.time < 0 || b.title.time < 0 || a.title.time == b.title.time) return true;
        // Another time on another page may be another time zone.
        return Collections.disjoint(a.pages, b.pages) && (a.title.time - b.title.time) % TIME_ZONE_STEP == 0;
    }

    public List<Entry> entries(long now) {
        if (entries != null && Math.abs(now - entriesAt) < ENTRIES_MS) return new ArrayList<>(entries);
        List<Way> later = new ArrayList<>(soon.values());
        later.removeIf(way -> way.starts <= now || way.starts > now + SOON_MS || ways.values().stream().anyMatch(other -> same(way, other)));
        List<Entry> entries = entries(ways.values(), false, now);
        entries.addAll(entries(later, true, now));
        this.entries = entries;
        entriesAt = now;
        return new ArrayList<>(entries);
    }

    private List<Entry> entries(Collection<Way> ways, boolean soon, long now) {
        Map<String, List<Way>> alike = new LinkedHashMap<>();
        for (Way way : ways) alike.computeIfAbsent(way.title.key(), k -> new ArrayList<>()).add(way);
        List<Entry> entries = new ArrayList<>();
        for (List<Way> some : alike.values()) for (List<Way> one : together(some)) {
            List<Way> best = new ArrayList<>(one);
            best.sort(Comparator.comparingLong((Way way) -> rank(way, now)).reversed().thenComparing(Comparator.comparingInt((Way way) -> way.height).reversed()));
            entries.add(new Entry(one, best, soon, marks));
        }
        return entries;
    }

    /** What worked last comes first, what failed a short time ago last. */
    private long rank(Way way, long now) {
        Long at = tried.get(way.url);
        if (at == null) at = tried.get(Urls.host(way.url));
        return at == null || at < 0 && now + at > FAILED_MS ? 0 : at < 0 ? -1 : at;
    }

    /** One that fits two others which do not fit each other belongs to either: nobody knows to which, so it stays alone. */
    private static List<List<Way>> together(List<Way> ways) {
        int n = ways.size();
        BitSet[] same = new BitSet[n];
        for (int i = 0; i < n; i++) (same[i] = new BitSet(n)).set(i);
        for (int i = 0; i < n; i++) for (int j = 0; j < i; j++) if (same(ways.get(i), ways.get(j))) {
            same[i].set(j);
            same[j].set(i);
        }
        BitSet torn = new BitSet(n), taken = new BitSet(n);
        for (int i = 0; i < n; i++) for (int j = same[i].nextSetBit(0); j >= 0 && !torn.get(i); j = same[i].nextSetBit(j + 1)) {
            BitSet missing = (BitSet) same[i].clone();
            missing.andNot(same[j]);
            if (!missing.isEmpty()) torn.set(i);
        }
        List<List<Way>> all = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (taken.get(i)) continue;
            List<Way> one = new ArrayList<>(List.of(ways.get(i)));
            for (int j = i + 1; j < n; j++) {
                if (torn.get(i) || torn.get(j) || !same[i].get(j)) continue;
                taken.set(j);
                one.add(ways.get(j));
            }
            all.add(one);
        }
        return all;
    }

    /**
     * Favourites first, what does not play yet last, the next to begin before the others. By page, one that is on several stands under each.
     * Without what is hidden.
     *
     * @param pages  the saved pages in their order, or null for groups by what it is
     * @param search only those with all these words; may be empty
     */
    public List<Group> groups(Saved saved, boolean byPage, String search, long now) {
        List<Entry> entries = entries(now);
        entries.removeIf(entry -> marks.isHidden(entry, now));
        if (!Title.words(search).isEmpty()) entries.removeIf(entry -> !fits(entry, saved, search));
        entries.sort(Comparator.comparingLong((Entry entry) -> entry.soon ? entry.starts() : 0).thenComparing(entry -> !entry.live()).thenComparing(entry -> entry.order).thenComparing(entry -> entry.id));
        Group favourites = new Group(Kind.FAVOURITES, ""), soon = new Group(Kind.SOON, "");
        Map<String, Group> some = byPage ? new LinkedHashMap<>() : new TreeMap<>();
        if (byPage) for (Saved.Page page : saved.pages) some.put(page.url, new Group(Kind.PAGE, page.url));
        for (Entry entry : entries) {
            if (entry.first()) {
                favourites.entries.add(entry);
            } else if (entry.soon) {
                soon.entries.add(entry);
            } else if (byPage) {
                for (String page : entry.pages()) if (some.containsKey(page)) some.get(page).entries.add(entry);
            } else {
                Kind kind = kind(entry);
                String name = kind == Kind.TOPIC ? entry.topic : "";
                Group group = some.computeIfAbsent(kind.ordinal() + Title.topicKey(name), k -> new Group(kind, name));
                group.entries.add(entry);
                // "Football" before "Football today" and "FOOTBALL".
                if (name.length() < group.name.length() || name.length() == group.name.length() && !name.equals(name.toUpperCase(Locale.ROOT))) group.name = name;
            }
        }
        List<Group> groups = new ArrayList<>(some.values());
        groups.add(0, favourites);
        groups.add(soon);
        groups.removeIf(group -> group.entries.isEmpty());
        return groups;
    }

    /** Channel 2 before channel 11. */
    private static String inOrder(String title) {
        StringBuilder all = new StringBuilder();
        for (String word : Title.words(title)) all.append(word.matches("\\d{1,8}") ? "0".repeat(9 - word.length()) : "").append(word).append(' ');
        return all.toString();
    }

    private static Kind kind(Entry entry) {
        if (!entry.topic.isEmpty()) return Kind.TOPIC;
        if (entry.match) return Kind.MATCHES;
        if (!entry.live()) return Kind.VIDEOS;
        List<String> words = Title.words(entry.title);
        boolean channel = !words.isEmpty() && words.get(words.size() - 1).matches("\\d{1,3}") || !Collections.disjoint(words, CHANNEL_WORDS);
        return channel ? Kind.CHANNELS : Kind.LIVE;
    }

    private static boolean fits(Entry entry, Saved saved, String search) {
        StringBuilder all = new StringBuilder(entry.title + " " + entry.topic);
        for (Saved.Page page : saved.pages) if (entry.pages().contains(page.url)) all.append(' ').append(page.name);
        for (Way way : entry.ways) all.append(' ').append(way.name);
        String text = " " + String.join(" ", Title.words(all.toString()));
        for (String word : Title.words(search)) if (!text.contains(" " + word)) return false;
        return true;
    }
}
