package com.carsoreo.streamcast.link;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Cookies that a host sets while the stream plays; they go back to it together with those the phone sent. */
final class Cookies {

    private final CookieManager received = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);

    void received(String url, Map<String, List<String>> headers) {
        URI uri = uri(url);
        if (uri == null) return;
        try {
            received.put(uri, headers);
        } catch (IOException | RuntimeException e) {
            // A cookie nobody can read is one less.
        }
    }

    /** The value of a Cookie header, or null. A received cookie takes the place of one of the same name in what the phone sent. */
    String header(String url, String fromPhone) {
        Map<String, String> all = new LinkedHashMap<>();
        if (fromPhone != null) {
            for (String pair : fromPhone.split(";")) {
                String[] parts = pair.trim().split("=", 2);
                if (!parts[0].isEmpty()) all.put(parts[0], parts.length == 2 ? "=" + parts[1] : "");
            }
        }
        URI uri = uri(url);
        if (uri != null) {
            for (HttpCookie cookie : received.getCookieStore().get(uri)) {
                if (Urls.path(url).startsWith(cookie.getPath() == null ? "/" : cookie.getPath())) all.put(cookie.getName(), "=" + cookie.getValue());
            }
        }
        StringBuilder header = new StringBuilder();
        for (Map.Entry<String, String> cookie : all.entrySet()) {
            header.append(header.length() == 0 ? "" : "; ").append(cookie.getKey()).append(cookie.getValue());
        }
        return header.length() == 0 ? null : header.toString();
    }

    /** Host and folder are all a cookie looks at; the rest may hold characters a URI cannot. */
    private static URI uri(String url) {
        try {
            String path = Urls.path(url).replaceAll("[^A-Za-z0-9/._~-]", "_");
            return URI.create(Urls.origin(url) + path);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
