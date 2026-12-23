package com.carsoreo.streamcast.link;

import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Sends every address in a playlist through the phone. */
public final class Playlist {

    private static final Pattern HLS_URI = Pattern.compile("(?<=[:,])((?:X-ASSET-)?URI=\")([^\"]*)(\")");
    private static final Pattern DASH_LINK = Pattern.compile(
            "(<(?:\\w+:)?(?:BaseURL|Location)(?:\\s[^>]*)?>\\s*|\\s(?:media|initialization|sourceURL|index)\\s*=\\s*[\"'])((?:https?://|/)[^\"'<]*)");

    private Playlist() {
    }

    public static boolean isHls(String text) {
        return (text.startsWith("\uFEFF") ? text.substring(1) : text).startsWith("#EXTM3U");
    }

    /** A list of qualities, not of segments. */
    public static boolean isMaster(String text) {
        return isHls(text) && text.contains("#EXT-X-STREAM-INF");
    }

    /** @param through gets a full web address and returns the one to put in its place */
    public static String rewriteHls(String text, String base, UnaryOperator<String> through) {
        StringBuilder out = new StringBuilder(text.length() * 2);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        for (String line : text.split("\r?\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("#EXT")) {
                Matcher m = HLS_URI.matcher(line);
                StringBuffer tag = new StringBuffer();
                while (m.find()) m.appendReplacement(tag, Matcher.quoteReplacement(m.group(1) + one(m.group(2), base, through) + m.group(3)));
                out.append(m.appendTail(tag));
            } else if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                out.append(line);
            } else {
                out.append(one(trimmed, base, through));
            }
            out.append('\n');
        }
        return out.toString();
    }

    /** Relative addresses stay: they are looked up below the manifest's own address, which goes through the phone already. */
    public static String rewriteDash(String text, String base, UnaryOperator<String> through) {
        Matcher m = DASH_LINK.matcher(text);
        StringBuffer out = new StringBuffer();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(m.group(1) + one(m.group(2), base, through)));
        return m.appendTail(out).toString();
    }

    /** data: and other schemes stay as they are. */
    private static String one(String link, String base, UnaryOperator<String> through) {
        String full = Urls.resolve(base, link);
        return Urls.isWeb(full) ? through.apply(full) : link;
    }
}
