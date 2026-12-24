package com.carsoreo.streamcast.link;

import java.util.ArrayList;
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
        Item item = add(request, kind, true);
        if ("master".equals(head)) item.master = true;
        if ("media".equals(head)) item.master = false;
        return item;
    }

    private Item add(Request request, Media.Kind kind, boolean byScript) {
        String key = Urls.origin(request.url) + Urls.path(request.url);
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

    /** The oldest file, or the oldest of all when there is none: many pages ask for a film in hundreds of small files, and its playlist is older than all of them. */
    private void forgetOne() {
        String oldest = null;
        for (Map.Entry<String, Item> entry : items.entrySet()) {
            if (oldest == null) oldest = entry.getKey();
            if (entry.getValue().kind == Media.Kind.FILE) {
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

    /** A quality of a list, or the beginning of a playlist's segments: these came after it, from the same host. */
    private boolean isPart(Item item) {
        boolean file = item.kind == Media.Kind.FILE;
        if (!file && !Boolean.FALSE.equals(item.master)) return false;
        for (Item other : items.values()) {
            boolean whole = file ? other.kind != Media.Kind.FILE : Boolean.TRUE.equals(other.master);
            if (whole && other.number < item.number && Urls.host(other.url).equals(Urls.host(item.url))) return true;
        }
        return false;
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

    public static boolean sameName(String a, String b) {
        return Urls.name(a).equals(Urls.name(b));
    }

    static int likeness(String oldUrl, Media.Kind kind, Item item) {
        if (item.kind != kind) return 0;
        int score = 0;
        if (Urls.name(oldUrl).equals(Urls.name(item.url))) score += 2;
        if (Urls.host(oldUrl).equals(Urls.host(item.url))) score += 1;
        if (score > 0 && Urls.path(oldUrl).equals(Urls.path(item.url))) score += 4;
        return score;
    }
}
