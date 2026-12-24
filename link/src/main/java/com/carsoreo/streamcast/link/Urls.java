package com.carsoreo.streamcast.link;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.Locale;

/** Takes addresses apart the forgiving way: many stream links hold characters that java.net.URI refuses. */
public final class Urls {

    private Urls() {
    }

    public static boolean isWeb(String url) {
        return url != null && (url.regionMatches(true, 0, "http://", 0, 7) || url.regionMatches(true, 0, "https://", 0, 8)) && !host(url).isEmpty();
    }

    /** Scheme, host and port, as in an Origin header: "https://a.example", "http://a.example:8081". Empty when there is none. */
    public static String origin(String url) {
        try {
            URL u = new URL(url);
            if (u.getHost().isEmpty()) return "";
            boolean usual = u.getPort() == -1 || u.getPort() == u.getDefaultPort();
            return u.getProtocol().toLowerCase(Locale.ROOT) + "://" + u.getHost().toLowerCase(Locale.ROOT) + (usual ? "" : ":" + u.getPort());
        } catch (MalformedURLException e) {
            return "";
        }
    }

    public static String host(String url) {
        try {
            return new URL(url).getHost().toLowerCase(Locale.ROOT);
        } catch (MalformedURLException e) {
            return "";
        }
    }

    /** Whether two hosts belong to one site: a.example.com and b.example.com. A guess, without the list of public suffixes; when unsure, no. */
    public static boolean sameSite(String hostA, String hostB) {
        if (hostA.equals(hostB)) return !hostA.isEmpty();
        String a = site(hostA);
        return !a.isEmpty() && a.equals(site(hostB));
    }

    private static String site(String host) {
        String[] parts = host.split("\\.");
        int n = parts.length;
        if (n < 2 || host.indexOf(':') >= 0 || parts[n - 1].matches("\\d+")) return "";          // an IP address
        if (parts[n - 1].length() == 2 && parts[n - 2].matches("com?|org?|net?|gov?|edu|ac|gob|nom|mil")) return n < 3 ? "" : parts[n - 3] + "." + parts[n - 2] + "." + parts[n - 1];          // example.co.uk
        return parts[n - 2] + "." + parts[n - 1];
    }

    /** From the first slash after the host on, without the fragment. */
    public static String pathAndQuery(String url) {
        int start = url.indexOf("://");
        int end = url.indexOf('#') < 0 ? url.length() : url.indexOf('#');
        for (int i = start < 0 ? 0 : start + 3; i < end; i++) {
            char c = url.charAt(i);
            if (c == '/') return url.substring(i, end);
            if (c == '?') return "/" + url.substring(i, end);
        }
        return "/";
    }

    public static String path(String url) {
        return pathAndQuery(url).split("\\?", 2)[0];
    }

    /** The last part of the path. */
    static String name(String url) {
        String path = path(url);
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** What a link in a page or playlist at this address means; null when it is no address. */
    public static String resolve(String base, String link) {
        try {
            if (link.startsWith("?")) return origin(base) + path(base) + link;
            return new URL(new URL(base), link).toString();
        } catch (MalformedURLException e) {
            return null;
        }
    }

    /** For messages and logs: links hold tokens, so only the host is named. */
    public static String forLog(String url) {
        String host = url == null ? "" : host(url);
        return host.isEmpty() ? "(no address)" : host;
    }
}
