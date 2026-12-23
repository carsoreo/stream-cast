package com.carsoreo.streamcast.link;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

/** What somebody typed or shared: an address, or words to search for. */
public final class Typed {

    private static final String SEARCH = "https://duckduckgo.com/?q=";

    private Typed() {
    }

    /** Null when there is nothing in it. */
    public static String address(String typed) {
        String text = typed == null ? "" : typed.trim();
        if (text.isEmpty()) return null;
        if (Urls.isWeb(text) && !text.contains(" ")) return text;
        // Shared text is often a title with the address behind it.
        for (String word : text.split("\\s+")) if (word.startsWith("https://") || word.startsWith("http://")) return word;
        if (text.matches("(?i)(localhost|[\\w-]+(\\.[\\w-]+)*\\.[a-z]{2,}|\\d{1,3}(\\.\\d{1,3}){3})(:\\d{1,5})?([/?#]\\S*)?")) {
            String host = text.split("[:/?#]", 2)[0];
            boolean home = host.equalsIgnoreCase("localhost") || PrivateAddress.clean(host, 80) != null;
            return (home ? "http://" : "https://") + text;
        }
        try {
            return SEARCH + URLEncoder.encode(text, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }
}
