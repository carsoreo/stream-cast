package com.carsoreo.streamcast.link;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What somebody has said about the things in the list: favorites, words that make one, and what is not to be shown. */
public final class Marks {

    /** One thing that plays, or a saved page with all that is on it. */
    public static final class Hidden {
        final String key;
        /** Of the thing; for a page empty. */
        public final String title;
        /** The address of a page, else null. */
        public final String page;
        /** From then on it is shown again; 0 for good. */
        public final long until;

        private Hidden(String key, String title, String page, long until) {
            this.key = key;
            this.title = title;
            this.page = page;
            this.until = until;
        }
    }

    /** Between title and topic of a mark. */
    private static final String ABOUT = " # ";
    /** Between a title that says little and its site. */
    private static final String ON = " @ ";
    private static final String PAGE = "page ";
    private static final int MOST = 500;
    public static final int LONGEST_WORD = 60;
    /** The night belongs to the day before. */
    private static final LocalTime DAY_BEGINS = LocalTime.of(5, 0);
    private static final int SHORTEST_DAY_HOURS = 5;

    private final Set<String> favourites = new LinkedHashSet<>();
    /** By their letters alone, with the way they were written. */
    private final Map<String, String> words = new LinkedHashMap<>();
    private final Map<String, Hidden> hidden = new LinkedHashMap<>();
    private final Runnable changed;

    Marks(Runnable changed) {
        this.changed = changed;
    }

    void read(JSONObject all, long now) {
        JSONArray favourites = all.optJSONArray("favourites"), words = all.optJSONArray("words"), hidden = all.optJSONArray("hidden");
        for (int i = 0; favourites != null && i < favourites.length(); i++) this.favourites.add(favourites.getString(i));
        for (int i = 0; words != null && i < words.length(); i++) add(words.getString(i));
        for (int i = 0; hidden != null && i < hidden.length(); i++) {
            JSONObject one = hidden.getJSONObject(i);
            if (one.optLong("until") == 0 || one.optLong("until") > now) hide(new Hidden(one.getString("key"), one.optString("title"), one.has("page") ? one.getString("page") : null, one.optLong("until")));
        }
    }

    void write(JSONObject all) {
        JSONArray hidden = new JSONArray();
        for (Hidden one : this.hidden.values()) hidden.put(new JSONObject().put("key", one.key).put("title", one.title).put("page", one.page).put("until", one.until));
        all.put("favourites", new JSONArray(favourites)).put("words", new JSONArray(words.values())).put("hidden", hidden);
    }

    // Favorites

    /** What is marked, also when it is not on now. */
    public Set<String> favourites() {
        return new LinkedHashSet<>(favourites);
    }

    /** Those of a file. */
    public void addFavourites(Collection<String> more) {
        for (String one : more) if (favourites.size() < MOST) favourites.add(one);
        changed.run();
    }

    public void favourite(OnNow.Entry entry, boolean now) {
        if (now) favourites.add(mark(entry));
        else favourites.removeIf(one -> isAbout(one, entry));
        changed.run();
    }

    boolean isFavourite(OnNow.Entry entry) {
        return favourites.stream().anyMatch(one -> isAbout(one, entry));
    }

    // Words

    /** As they were written, in that order. */
    public List<String> words() {
        return new ArrayList<>(words.values());
    }

    /** @return false when there is no word in it, or it is there already */
    public boolean add(String word) {
        if (!isWord(word) || words.size() >= MOST || words.putIfAbsent(Title.withoutClub(word), word.trim()) != null) return false;
        changed.run();
        return true;
    }

    static boolean isWord(String word) {
        return word.trim().length() <= LONGEST_WORD && !Title.withoutClub(word).isEmpty();
    }

    public void remove(String word) {
        words.remove(Title.withoutClub(word));
        changed.run();
    }

    public boolean has(String word) {
        return words.containsKey(Title.withoutClub(word));
    }

    /** Those that one of its names, or its topic, has as whole words. */
    List<String> wordsIn(Collection<String> names) {
        List<String> all = new ArrayList<>();
        if (words.isEmpty()) return all;
        Set<String> texts = new LinkedHashSet<>();
        for (String name : names) texts.add(" " + letters(name) + " ");
        for (Map.Entry<String, String> word : words.entrySet()) if (texts.stream().anyMatch(text -> text.contains(" " + word.getKey() + " "))) all.add(word.getValue());
        return all;
    }

    private static String letters(String text) {
        return String.join(" ", Title.words(text));
    }

    // Hidden

    public void hide(OnNow.Entry entry, long until) {
        hide(new Hidden(mark(entry), entry.title, null, until));
    }

    public void hidePage(String url, long until) {
        hide(new Hidden(PAGE + url, "", url, until));
    }

    private void hide(Hidden one) {
        if (hidden.size() >= MOST && !hidden.containsKey(one.key)) hidden.remove(hidden.keySet().iterator().next());
        hidden.put(one.key, one);
        changed.run();
    }

    public void show(Hidden one) {
        hidden.remove(one.key);
        changed.run();
    }

    /** The last one first. What was hidden for a day that is over is forgotten here. */
    public List<Hidden> hidden(long now) {
        if (hidden.values().removeIf(one -> one.until != 0 && one.until <= now)) changed.run();
        List<Hidden> all = new ArrayList<>();
        for (Hidden one : hidden.values()) all.add(0, one);
        return all;
    }

    public boolean isHidden(OnNow.Entry entry, long now) {
        for (Hidden one : hidden.values()) if (one.page == null && (one.until == 0 || one.until > now) && isAbout(one.key, entry)) return true;
        return false;
    }

    /** Null when it is shown. */
    public Hidden page(String url, long now) {
        for (Hidden one : hidden(now)) if (url.equals(one.page)) return one;
        return null;
    }

    /** The saved pages that are looked at. */
    public List<Saved.Page> shown(Saved saved, long now) {
        List<Saved.Page> pages = new ArrayList<>(saved.pages);
        pages.removeIf(page -> page(page.url, now) != null);
        return pages;
    }

    /** Pages that are no longer saved. */
    void only(Collection<String> saved) {
        hidden.values().removeIf(one -> one.page != null && !saved.contains(one.page));
    }

    /** The end of today for somebody who watches until late: the next morning, but not one that is about to begin. */
    public static long endOfDay(long now, ZoneId zone) {
        ZonedDateTime earliest = Instant.ofEpochMilli(now).atZone(zone).plusHours(SHORTEST_DAY_HOURS);
        ZonedDateTime morning = earliest.with(DAY_BEGINS);
        return (morning.isBefore(earliest) ? morning.plusDays(1) : morning).toInstant().toEpochMilli();
    }

    // How a thing is known again

    /** By the title. When that says little, only on the same site. */
    static String key(String title, boolean says, String url) {
        return title + (says ? "" : ON + Urls.host(url));
    }

    private static String mark(OnNow.Entry entry) {
        return entry.keys.iterator().next() + ABOUT + Title.topicKey(entry.topic);
    }

    /** Clubs meet in several sports; but not every page says in which. */
    private static boolean isAbout(String mark, OnNow.Entry entry) {
        // Every entry asks about every mark: most have another name.
        int end = -1;
        for (String key : entry.keys) if (mark.startsWith(key) && mark.startsWith(ABOUT, key.length())) end = Math.max(end, key.length());
        if (end < 0 || end != mark.lastIndexOf(ABOUT)) return false;
        String topic = mark.substring(end + ABOUT.length());
        return topic.isEmpty() || entry.topic.isEmpty() || topic.equals(Title.topicKey(entry.topic));
    }

    /** Whether a favourite names a site of the home network. */
    static boolean isAtHome(String favourite) {
        String key = favourite.split(ABOUT, 2)[0];
        return key.contains(ON) && PrivateAddress.isHome("http://" + key.substring(key.lastIndexOf(ON) + ON.length()) + "/");
    }
}
