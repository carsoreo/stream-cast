package com.carsoreo.streamcast.link;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** The links of a page that may lead to something to watch. What the page's own script says about them may be anything. */
public final class PageLinks {

    public static final class Link {
        public final String url;
        public final String name;
        /** The words above it and its neighbours, empty when there are none. */
        public final String heading;
        /** A heading further up that names the sport, such as "Football" over "Premier League"; empty when there is none. */
        public final String over;
        /** When it begins, 0 when the page does not say so in a way that cannot be misread. */
        public final long starts;

        Link(String url, String name, String heading, String over, long starts) {
            this.url = url;
            this.name = name;
            this.heading = heading;
            this.over = over;
            this.starts = starts;
        }
    }

    private static final int MOST = 200;
    private static final int LONGEST_NAME = 120;
    /** With fewer links than this in the page itself, those in its menus count too. */
    private static final int FEW = 3;

    private static final Set<String> ELSEWHERE = Set.of("facebook.com", "twitter.com", "x.com", "instagram.com", "t.me", "telegram.me", "telegram.org",
            "whatsapp.com", "wa.me", "discord.gg", "discord.com", "reddit.com", "pinterest.com", "linkedin.com", "tiktok.com", "patreon.com", "ko-fi.com",
            "paypal.com", "paypal.me", "play.google.com", "apps.apple.com");
    private static final Set<String> NOT_PAGES = Set.of("jpg", "jpeg", "png", "gif", "webp", "svg", "ico", "css", "js", "json", "xml", "rss", "txt", "pdf",
            "zip", "rar", "7z", "apk", "exe", "dmg", "msi", "torrent", "srt", "vtt");
    /** A whole part of the path, so that "/contact" goes and "/first-contact" stays. */
    private static final String ABOUT_THE_SITE = "(?i)(login|log-in|signin|sign-in|signup|sign-up|register|logout|account|privacy|privacy-policy|terms|terms-of-service|tos"
            + "|cookies|cookie-policy|contact|contact-us|about|about-us|dmca|faq|help|advertise|donate|imprint|impressum|feed|rss|delete|remove|unsubscribe)(\\.(html?|php|aspx?))?";

    /** Where they were found. */
    public final String page;
    public final String title;
    /** Those worth a look. */
    public final List<Link> links;
    /** The addresses of all, menus and the like too. */
    public final Set<String> all;
    /** It has a player, or a frame that may hold one. */
    public final boolean player;

    /** The links are opened by themselves: none may do something. */
    private static final String DOES_SOMETHING = "(?i).*[?&][^=&]*=(log-?out|sign-?out|delete|remove|unsubscribe|vote|buy)(&.*)?";

    private PageLinks(String page, String title, List<Link> links, Set<String> all, boolean player) {
        this.page = page;
        this.title = title;
        this.links = links;
        this.all = all;
        this.player = player;
    }

    /**
     * @param from   the address of the page they are in, null when it can be any
     * @param script what assets/links.js answers: {"page": …, "title": …, "player": true, "links": [{"url": …, "name": …, "headings": […], "starts": …, "menu": true}, …]}
     * @param unwanted addresses to leave out, advertising for example
     * @return none when the answer comes from another page: the browser was still at the one before
     */
    public static PageLinks of(String from, String script, Predicate<String> unwanted) {
        String page = "", title = "";
        Set<String> urls = new HashSet<>();
        boolean player = false;
        Map<String, Link> inPage = new LinkedHashMap<>(), inMenus = new LinkedHashMap<>();
        try {
            JSONObject answer = new JSONObject(script);
            page = answer.getString("page");
            if (from != null && !samePage(from, page)) return new PageLinks(from, "", List.of(), Set.of(), true);
            title = name(answer.optString("title"));
            player = answer.optBoolean("player");
            JSONArray all = answer.getJSONArray("links");
            for (int i = 0; i < all.length(); i++) {
                JSONObject one = all.optJSONObject(i);
                if (one == null) continue;
                String url = clean(one.optString("url"));
                urls.add(url);
                if (!wanted(page, url) || unwanted.test(url)) continue;
                String name = name(one.optString("name"));
                Map<String, Link> to = one.optBoolean("menu") ? inMenus : inPage;
                // A picture and a title often lead to the same page.
                Link there = to.get(url);
                if (there == null || name.length() > there.name.length()) to.put(url, link(url, name, one));
            }
        } catch (JSONException e) {
            return new PageLinks(String.valueOf(from), "", List.of(), Set.of(), true);
        }
        if (inPage.size() < FEW) for (Map.Entry<String, Link> link : inMenus.entrySet()) inPage.putIfAbsent(link.getKey(), link.getValue());
        List<Link> links = new ArrayList<>();
        for (Link link : inPage.values()) {
            if (links.size() == MOST) break;
            links.add(link.name.isEmpty() ? new Link(link.url, fromAddress(link.url), link.heading, link.over, link.starts) : link);
        }
        return new PageLinks(page, title, links, urls, player);
    }

    private static Link link(String url, String name, JSONObject said) {
        List<String> headings = new ArrayList<>();
        JSONArray all = said.optJSONArray("headings");
        for (int i = 0; all != null && i < all.length(); i++) headings.add(name(all.optString(i)));
        String heading = headings.isEmpty() ? "" : headings.get(0), over = "";
        for (int i = headings.size() - 1; i > 0; i--) if (!Sport.in(headings.get(i)).isEmpty()) over = headings.get(i);
        // "Football", and below it "Today".
        boolean says = Title.isTopic(heading);
        return new Link(url, name, says || over.isEmpty() ? heading : over, says ? over : "", Math.max(0, said.optLong("starts")));
    }

    /** Whether two addresses are one page. */
    public static boolean samePage(String a, String b) {
        return a != null && b != null && clean(a).equals(clean(b));
    }

    /** Without the fragment, which only names a place in the page, unless a script uses it as the path. */
    private static String clean(String url) {
        int hash = url.indexOf('#');
        return hash < 0 || url.startsWith("#/", hash) || url.startsWith("#!", hash) ? url : url.substring(0, hash);
    }

    private static boolean wanted(String page, String url) {
        if (!Urls.isWeb(url) || samePage(page, url)) return false;
        String host = Urls.host(url);
        for (String other : ELSEWHERE) if (host.equals(other) || host.endsWith("." + other)) return false;
        if (NOT_PAGES.contains(Media.extension(url))) return false;
        if (PrivateAddress.isHome(url) && !PrivateAddress.isHome(page) || Urls.pathAndQuery(url).matches(DOES_SOMETHING)) return false;
        String path = Urls.path(url);
        boolean start = path.equals("/") && Urls.pathAndQuery(url).equals("/") && url.indexOf('#') < 0;
        if (start && Urls.sameSite(host, Urls.host(page))) return false;          // back to the site's first page
        for (String part : path.split("/")) if (part.matches(ABOUT_THE_SITE)) return false;
        return true;
    }

    private static String name(String text) {
        String name = text.replaceAll("[\\s\\u00a0]+", " ").trim();
        return name.length() > LONGEST_NAME ? name.substring(0, LONGEST_NAME).trim() + "…" : name;
    }

    /** "/watch/channel-one.html" is "channel one". */
    private static String fromAddress(String url) {
        String path = Urls.path(url).replaceAll("/+$", "");
        String name = path.substring(path.lastIndexOf('/') + 1).replaceAll("(?i)\\.(html?|php|aspx?)$", "").replaceAll("[-_+]+|%20", " ").trim();
        return name.isEmpty() ? Urls.host(url) : name.toLowerCase(Locale.ROOT);
    }
}
