package com.carsoreo.streamcast.link;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Sorts the headers a page sent with a request: those that go with every request for the stream, those that are only for the host
 * they were sent to, and those that belong to that one request and are left out.
 */
public final class HeaderChoice {

    /** These name the page and the browser. The playlist, the keys and the segments may each be on a host of their own. */
    private static final Set<String> EVERYWHERE = Set.of("referer", "origin", "user-agent", "accept-language");

    private static final Set<String> NEVER = Set.of("host", "connection", "proxy-connection", "keep-alive", "content-length", "content-type",
            "transfer-encoding", "te", "upgrade", "expect", "range", "accept", "accept-encoding", "cache-control", "pragma", "cookie");

    private HeaderChoice() {
    }

    public static Map<String, String> everywhere(Map<String, String> sent, String url, boolean byScript) {
        Map<String, String> chosen = pick(sent, true);
        // A script's request to another host always has an Origin, but WebView does not list it.
        String page = Urls.origin(chosen.getOrDefault("Referer", ""));
        if (byScript && !chosen.containsKey("Origin") && !page.isEmpty() && !page.equals(Urls.origin(url))) chosen.put("Origin", page);
        return chosen;
    }

    /** @param app the package name of the browser: WebView may add it as X-Requested-With, the page did not send that */
    public static Map<String, String> onlyThere(Map<String, String> sent, String cookie, String app) {
        Map<String, String> chosen = pick(sent, false);
        if (app != null && app.equals(chosen.get("X-Requested-With"))) chosen.remove("X-Requested-With");
        if (cookie != null && !cookie.isEmpty()) chosen.put("Cookie", cookie);
        chosen.values().removeIf(value -> !isValue(value));
        return chosen;
    }

    private static Map<String, String> pick(Map<String, String> sent, boolean everywhere) {
        Map<String, String> chosen = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Map.Entry<String, String> header : sent.entrySet()) {
            String name = header.getKey().toLowerCase(Locale.ROOT);
            if (NEVER.contains(name) || name.startsWith("if-") || name.startsWith("sec-")) continue;
            if (EVERYWHERE.contains(name) == everywhere && isName(name) && isValue(header.getValue())) chosen.put(header.getKey(), header.getValue());
        }
        return chosen;
    }

    static boolean isName(String name) {
        return name != null && name.matches("[A-Za-z0-9!#$%&'*+.^_`|~-]{1,100}");
    }

    /** No line breaks: they would start a header of their own. */
    static boolean isValue(String value) {
        if (value == null || value.length() > 16_384) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < ' ' && c != '\t' || c == 127) return false;
        }
        return true;
    }
}
