package com.carsoreo.streamcast.link;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The saved pages and favorites as a file, for another phone or for the app under another key. People pass such files on: no cookies, no
 * tokens, nothing about the home network. What is read goes through the same sieve, as it may come from anybody.
 */
public final class SavedFile {

    private static final String APP = "Stream Cast";
    private static final int FORMAT = 1;
    private static final int MOST = 500, LONGEST = 200, LONGEST_ADDRESS = 4_000;
    /** What would break the line, or turn the words around it: then a page could show another address than its own. */
    private static final Pattern NOT_SHOWN = Pattern.compile("[\\p{Cc}\\p{Zl}\\p{Zp}\\u061c\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069]+");
    /** Nobody has more to say than that. */
    public static final int MOST_BYTES = 1 << 20;

    /** Address and name. */
    public final Map<String, String> pages = new LinkedHashMap<>();
    /** See {@link Marks#favourites} and {@link Marks#words}. */
    public final List<String> favourites = new ArrayList<>(), words = new ArrayList<>();
    /** The names of the pages that are not in it. */
    public final List<String> leftOut = new ArrayList<>();
    /** The names of the pages whose address is shorter now, as there was a key in it. */
    public final List<String> shortened = new ArrayList<>();

    private SavedFile() {
    }

    public static SavedFile of(Saved saved, Marks marks) {
        SavedFile file = new SavedFile();
        for (Saved.Page page : saved.pages) file.page(page.url, page.name);
        for (String one : marks.favourites()) add(one, file.favourites);
        for (String one : marks.words()) add(one, file.words);
        return file;
    }

    /** Null when it is not such a file. */
    public static SavedFile parse(String json) {
        SavedFile file = new SavedFile();
        try {
            JSONObject all = new JSONObject(json);
            if (!APP.equals(all.optString("app"))) return null;
            JSONArray pages = all.optJSONArray("pages"), favourites = all.optJSONArray("favorites"), words = all.optJSONArray("words");
            for (int i = 0; pages != null && i < pages.length(); i++) {
                JSONObject one = pages.optJSONObject(i);
                if (one != null) file.page(one.optString("url"), one.optString("name"));
            }
            for (int i = 0; favourites != null && i < favourites.length(); i++) add(favourites.optString(i), file.favourites);
            for (int i = 0; words != null && i < words.length(); i++) if (Marks.isWord(words.optString(i))) add(words.optString(i), file.words);
        } catch (JSONException | StackOverflowError e) {          // Android goes as deep as the file does
            return null;
        }
        return file;
    }

    private void page(String url, String name) {
        name = NOT_SHOWN.matcher(name).replaceAll(" ").trim();
        String clean = url.length() > LONGEST_ADDRESS ? null : PublicAddress.of(url), shown = PublicAddress.mayBeSeen(name) ? name : "";
        if (shown.length() > LONGEST) shown = shown.substring(0, LONGEST);
        if (clean == null || pages.size() >= MOST) leftOut.add(name.isEmpty() ? Urls.host(url) : name);
        else if (pages.putIfAbsent(clean, shown.isEmpty() ? Urls.host(clean) : shown) == null && !clean.equals(url)) shortened.add(name);
    }

    private static void add(String said, List<String> to) {
        String one = NOT_SHOWN.matcher(said).replaceAll(" ");
        boolean fits = !one.trim().isEmpty() && one.length() <= LONGEST && to.size() < MOST && !to.contains(one);
        if (fits && PublicAddress.mayBeSeen(one) && !Marks.isAtHome(one)) to.add(one);
    }

    public String toJson() {
        JSONArray all = new JSONArray();
        for (Map.Entry<String, String> page : pages.entrySet()) all.put(new JSONObject().put("url", page.getKey()).put("name", page.getValue()));
        return new JSONObject().put("app", APP).put("format", FORMAT).put("pages", all).put("favorites", new JSONArray(favourites)).put("words", new JSONArray(words)).toString(2);
    }

    /** The saved pages with those of the file; what is there already keeps its name. */
    public Saved into(Saved saved) {
        for (Map.Entry<String, String> page : pages.entrySet()) saved = saved.with(page.getKey(), page.getValue());
        return saved;
    }

    public void into(Marks marks) {
        marks.addFavourites(favourites);
        for (String word : words) marks.add(word);
    }
}
