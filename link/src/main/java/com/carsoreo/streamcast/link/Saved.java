package com.carsoreo.streamcast.link;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** The pages somebody comes back to, the newest last. Does not change: every change is a new list. */
public final class Saved {

    public static final class Page {
        public final String url;
        public final String name;
        /** The addresses on the way to its streams that played, the latest first. */
        public final List<String> worked;

        Page(String url, String name, List<String> worked) {
            this.url = url;
            this.name = name;
            this.worked = List.copyOf(worked);
        }
    }

    private static final int MOST_WORKED = 60;

    public final List<Page> pages;

    private Saved(List<Page> pages) {
        this.pages = List.copyOf(pages);
    }

    /** Empty when there is nothing, or nothing that can be read. */
    public static Saved parse(String json) {
        List<Page> pages = new ArrayList<>();
        try {
            JSONArray all = new JSONArray(json == null ? "[]" : json);
            for (int i = 0; i < all.length(); i++) {
                JSONObject one = all.getJSONObject(i);
                if (!Urls.isWeb(one.optString("url"))) continue;
                List<String> worked = new ArrayList<>();
                JSONArray ways = one.optJSONArray("worked");
                for (int j = 0; ways != null && j < ways.length(); j++) worked.add(ways.optString(j));
                pages.add(new Page(one.getString("url"), one.optString("name"), worked));
            }
        } catch (JSONException e) {
            return new Saved(List.of());
        }
        return new Saved(pages);
    }

    public String toJson() {
        JSONArray all = new JSONArray();
        for (Page page : pages) all.put(new JSONObject().put("url", page.url).put("name", page.name).put("worked", new JSONArray(page.worked)));
        return all.toString();
    }

    public boolean has(String url) {
        for (Page page : pages) if (PageLinks.samePage(page.url, url)) return true;
        return false;
    }

    public Saved with(String url, String name) {
        if (!Urls.isWeb(url) || has(url)) return this;
        List<Page> more = new ArrayList<>(pages);
        more.add(new Page(url, name == null || name.isEmpty() ? Urls.host(url) : name, List.of()));
        return new Saved(more);
    }

    /** Empty for a page that is not saved. */
    public List<String> worked(String url) {
        for (Page page : pages) if (PageLinks.samePage(page.url, url)) return page.worked;
        return List.of();
    }

    public Saved worked(String url, Collection<String> now) {
        List<Page> same = new ArrayList<>(pages);
        same.replaceAll(page -> {
            if (!PageLinks.samePage(page.url, url)) return page;
            Set<String> all = new LinkedHashSet<>(now);
            all.addAll(page.worked);
            List<String> few = new ArrayList<>(all);
            return new Page(page.url, page.name, few.subList(0, Math.min(MOST_WORKED, few.size())));
        });
        return new Saved(same);
    }

    public Saved without(String url) {
        List<Page> fewer = new ArrayList<>(pages);
        fewer.removeIf(page -> page.url.equals(url));
        return new Saved(fewer);
    }

    public Saved renamed(String url, String name) {
        List<Page> same = new ArrayList<>(pages);
        same.replaceAll(page -> page.url.equals(url) ? new Page(url, name, page.worked) : page);
        return new Saved(same);
    }
}
