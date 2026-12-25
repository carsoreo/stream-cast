package com.carsoreo.streamcast.link;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The streams that the open page has asked for. Requests come from the browser's threads, the rest from the screen's. */
public final class Found {

    public static final class Item {
        /** The newest address: a link with a new token takes the place of the old one. */
        public String url;
        public Media.Kind kind;
        /** True for the playlist that lists the qualities, false for one quality, null when nobody looked inside. */
        public Boolean master;
        public long at;
        /** Null until somebody has tried it. */
        public StreamProbe.Facts facts;
        Map<String, String> headers;
        boolean byScript;
        private int number;

        private int rank() {
            if (kind == Media.Kind.FILE) return 1;
            if (kind == Media.Kind.DASH || Boolean.TRUE.equals(master)) return 4;
            return master == null ? 3 : 2;
        }
    }

    private static final class Request {
        String url;
        Map<String, String> headers;
        String cookie;
        long at;
    }

    private static final int KEEP_REQUESTS = 300;
    private static final int KEEP_ITEMS = 30;

    private final String app;
    private final LinkedHashMap<String, Request> requests = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Request> eldest) {
            return size() > KEEP_REQUESTS;
        }
    };
    private final LinkedHashMap<String, Item> items = new LinkedHashMap<>();
    private final Map<String, Map<String, String>> hosts = new TreeMap<>();
    private int count;
    /** Of the page, as its script says; empty until somebody has asked. */
    public volatile String title = "";

    /** @param app the browser's package name, see {@link HeaderChoice#onlyThere} */
    public Found(String app) {
        this.app = app;
    }

    public synchronized void newPage() {
        requests.clear();
        items.clear();
        hosts.clear();
    }

    /** Every request of the page. Returns the stream when it is one, else null. */
    public synchronized Item request(String url, Map<String, String> headers, String cookie, long now) {
        if (!Urls.isWeb(url)) return null;
        Request request = new Request();
        request.url = url;
        request.headers = headers;
        request.cookie = cookie;
        request.at = now;
        requests.remove(url);
        requests.put(url, request);
        Media.Kind kind = Media.byUrl(url);
        if (kind == Media.Kind.NONE) return null;
        keepForHost(request);
        return kind.plays() ? add(request, kind, kind != Media.Kind.FILE) : null;
    }

    /**
     * What a script in the page saw of an answer. The page can say anything here, so this only counts for an address that the
     * browser has really asked for.
     *
     * @param head "master" or "media" when the answer was read and is a playlist, else empty
     */
    public synchronized Item answer(String asked, String contentType, String head) {
        Request request = requests.get(asked);
        if (request == null) return null;
        Media.Kind kind = "master".equals(head) || "media".equals(head) ? Media.Kind.HLS : Media.byUrl(asked);
        if (kind == Media.Kind.NONE) kind = Media.byType(contentType);
        if (kind == Media.Kind.NONE) return null;
        keepForHost(request);
        if (!kind.plays()) return null;
        Item known = items.get(key(request.url));
        // A video tag only says that there is a video. That it is a list is known better already.
        if (head.isEmpty() && kind == Media.Kind.FILE && known != null && known.kind != Media.Kind.FILE) return null;
        if (head.isEmpty()) return add(request, kind, true);
        // Now it is known what this address is, so it no longer needs an entry of its own.
        if (!request.url.equals(key(request.url))) items.remove(request.url);
        boolean master = "master".equals(head);
        Item list = items.get(key(request.url));
        Item item = put(master || list == null || !Boolean.TRUE.equals(list.master) ? key(request.url) : key(request.url) + " media", request, kind, true);
        item.master = master;
        return item;
    }

    /**
     * What a video tag names, whether or not the browser has asked for it yet. A page can name anything, as it can ask for anything.
     *
     * @param page the one with the tag
     */
    public synchronized Item named(String url, String contentType, String page, String userAgent, String cookie, long now) {
        if (!Urls.isWeb(url) || has(url)) return null;
        Media.Kind kind = Media.byUrl(url);
        if (kind == Media.Kind.NONE) kind = Media.byType(contentType);
        if (kind == Media.Kind.NONE) kind = Media.Kind.FILE;
        if (!kind.plays()) return null;
        Request request = requests.get(url);
        if (request == null) {
            request = new Request();
            request.url = url;
            request.headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            request.headers.put("User-Agent", userAgent);
            // As the browser would: another site only hears which site it was.
            if (Urls.isWeb(page)) {
                int end = page.indexOf('#');
                request.headers.put("Referer", !Urls.origin(page).equals(Urls.origin(url)) ? Urls.origin(page) + "/" : end < 0 ? page : page.substring(0, end));
            }
            request.cookie = cookie;
            request.at = now;
        }
        keepForHost(request);
        return add(request, kind, false);
    }

    /** A link with a new token has the same path. */
    private static String key(String url) {
        return Urls.origin(url) + Urls.path(url);
    }

    /** Some sites serve everything at one path. Next to a list of qualities, another address there may be one of them: it must not take its place. */
    private Item add(Request request, Media.Kind kind, boolean byScript) {
        Item there = items.get(key(request.url));
        boolean unsure = there != null && Boolean.TRUE.equals(there.master) && !there.url.equals(request.url);
        return put(unsure ? request.url : key(request.url), request, kind, byScript);
    }

    private Item put(String key, Request request, Media.Kind kind, boolean byScript) {
        Item item = items.get(key);
        if (item == null) {
            if (items.size() >= KEEP_ITEMS) forgetOne();
            item = new Item();
            item.number = ++count;
            items.put(key, item);
        }
        item.url = request.url;
        item.kind = kind;
        item.at = request.at;
        item.headers = request.headers;
        item.byScript = byScript;
        return item;
    }

    /** The oldest file or part, or the oldest of all when there is none: many pages ask for a film in hundreds of small files, and its playlist is older than all of them. */
    private void forgetOne() {
        String oldest = null;
        for (Map.Entry<String, Item> entry : items.entrySet()) {
            if (oldest == null) oldest = entry.getKey();
            if (entry.getValue().kind == Media.Kind.FILE || isPart(entry.getValue())) {
                oldest = entry.getKey();
                break;
            }
        }
        items.remove(oldest);
    }

    private void keepForHost(Request request) {
        Map<String, String> own = HeaderChoice.onlyThere(request.headers, request.cookie, app);
        if (!own.isEmpty()) hosts.computeIfAbsent(Stream.hostKey(request.url), k -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER)).putAll(own);
    }

    /** The likeliest first: a list of qualities, then other playlists, then single files (often advertising or segments). */
    public synchronized List<Item> all() {
        List<Item> sorted = new ArrayList<>(items.values());
        sorted.removeIf(this::isPart);
        sorted.sort((a, b) -> {
            if (a.rank() != b.rank()) return b.rank() - a.rank();
            // Of playlists nobody looked into, the first is the list of qualities; else the newest is what plays now.
            return a.rank() == 3 ? a.number - b.number : b.number - a.number;
        });
        return sorted;
    }

    /** A quality of a list, or one of a playlist's segments: these came after it, and lie in its folder or below. */
    private boolean isPart(Item item) {
        boolean file = item.kind == Media.Kind.FILE;
        if (!file && !Boolean.FALSE.equals(item.master)) return false;
        for (Item other : items.values()) {
            boolean whole = file ? other.kind != Media.Kind.FILE : Boolean.TRUE.equals(other.master);
            if (whole && other.number < item.number && key(item.url).startsWith(folder(other.url))) return true;
        }
        return false;
    }

    private static String folder(String url) {
        String key = key(url);
        return key.substring(0, key.lastIndexOf('/') + 1);
    }

    /** Whether this address, or an older one of the same path, is one of the streams. */
    public synchronized boolean has(String url) {
        return items.containsKey(url) || items.containsKey(key(url));
    }

    /** This one alone, with what it needs: without the hundreds of other requests of its page. */
    public synchronized Found only(Item item) {
        Found one = new Found(app);
        one.title = title;
        one.hosts.putAll(hosts);
        one.items.put(item.url, item);
        return one;
    }

    public synchronized Stream stream(Item item, String id, String title) {
        Map<String, Map<String, String>> copy = new TreeMap<>();
        for (Map.Entry<String, Map<String, String>> host : hosts.entrySet()) copy.put(host.getKey(), new TreeMap<>(host.getValue()));
        return new Stream(id, item.url, item.kind, title, HeaderChoice.everywhere(item.headers, item.url, item.byScript), copy);
    }

    /** The one that takes the place of a link that ran out: the same kind, and the same host or the same file name. Null when none does. */
    public static Item successor(String oldUrl, Media.Kind kind, Collection<Item> candidates) {
        Item best = null;
        int most = 0;
        for (Item item : candidates) {
            int score = likeness(oldUrl, kind, item);
            if (score > most) {
                most = score;
                best = item;
            }
        }
        return best;
    }

    /** How sure it is that this address is the same stream with a new link: 2 same path, 1 same file name, 0 neither. */
    public static int sameness(String a, String b) {
        return Urls.path(a).equals(Urls.path(b)) ? 2 : Urls.name(a).equals(Urls.name(b)) ? 1 : 0;
    }

    static int likeness(String oldUrl, Media.Kind kind, Item item) {
        if (item.kind != kind) return 0;
        int score = 0;
        if (Urls.name(oldUrl).equals(Urls.name(item.url))) score += 200;
        if (Urls.host(oldUrl).equals(Urls.host(item.url))) score += 100;
        if (score == 0) return 0;
        String[] was = Urls.path(oldUrl).split("/"), is = Urls.path(item.url).split("/");
        if (Arrays.equals(was, is)) return score + 400;
        // Several channels on one page: /news/token/index.m3u8 is more like /news/other/index.m3u8 than like /sports/other/index.m3u8.
        for (int i = 0; i < Math.min(Math.min(was.length, is.length), 90); i++) if (was[i].equals(is[i])) score++;
        return score;
    }
}
