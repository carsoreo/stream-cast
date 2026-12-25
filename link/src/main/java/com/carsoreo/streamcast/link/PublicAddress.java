package com.carsoreo.streamcast.link;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The address of a page as one may give it to somebody else: nothing at home, and nobody's key to it. */
final class PublicAddress {

    private static final Pattern PARTS = Pattern.compile("(?i)(https?://)([^/?#]*)([^?#]*)(\\?[^#]*)?(#.*)?", Pattern.DOTALL);
    private static final Pattern NUMBERS = Pattern.compile("(?<![\\d.])\\d{1,3}(?:\\.\\d{1,3}){3}(?![\\d.])");
    private static final Pattern NUMBERS_IN_HOST = Pattern.compile("(?<!\\d)\\d{1,3}(?:[.-]\\d{1,3}){3}(?!\\d)");
    /** What a parameter with somebody's key is called. */
    private static final Pattern SECRET = Pattern.compile("(?i)(.*[_.-])?(key|sig|sid|pass|pwd|hash|code|auth|user|username|login|e-?mail|jwt|ticket|otp|pin)([_.-].*)?"
            + "|.*(token|secret|signature|password|session|sessid|apikey|authorization|credential|hmac).*");
    private static final Pattern PASSWORD = Pattern.compile("//[^/?#:@]*:[^/?#@]*@");
    private static final Pattern UUID = Pattern.compile("(?i).*[0-9a-f]{8}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{12}.*");
    private static final int SHORTEST_KEY = 12, LONG = 20;

    private PublicAddress() {
    }

    /** Without name, password and the parameters that hold a key. Null for one at home, and when the key is a part of the way there. */
    static String of(String url) {
        if (!Urls.isWeb(url) || url.matches("(?s).*[\\s\\\\\\p{Cntrl}].*") || PrivateAddress.isHome(url)) return null;
        Matcher m = PARTS.matcher(url);
        if (!m.matches()) return null;
        String host = m.group(2).substring(m.group(2).lastIndexOf('@') + 1), path = m.group(3).replaceAll(";[^/]*", "");
        if (namesHome(host, NUMBERS_IN_HOST) || namesKey(plain(path))) return null;
        for (String part : path.split("/")) if (!mayBeSeen(plain(part))) return null;
        StringBuilder query = new StringBuilder();
        if (m.group(4) != null) for (String one : m.group(4).substring(1).split("&")) {
            String[] said = one.split("=", 2);
            boolean secret = said.length > 1 && SECRET.matcher(plain(said[0])).matches() || !mayBeSeen(plain(said[0])) || said.length > 1 && (!mayBeSeen(plain(said[1])) || namesKey(plain(said[1])));
            if (!secret && !one.isEmpty()) query.append(query.length() == 0 ? '?' : '&').append(one);
        }
        String place = m.group(5) == null ? "" : m.group(5);
        for (String part : place.split("[/?&=#]")) if (!mayBeSeen(plain(part)) || SECRET.matcher(plain(part)).matches()) place = "";
        return m.group(1) + host + path + query + place;
    }

    /** Whether there is neither a key nor something at home in it. */
    static boolean mayBeSeen(String text) {
        if (UUID.matcher(text).matches() || namesHome(text, NUMBERS)) return false;
        for (String word : text.split("[^\\p{L}\\p{N}]+")) if (isKey(word)) return false;
        for (String word : text.split("\\s+")) if (Urls.isWeb(word) && PrivateAddress.isHome(word)) return false;
        return true;
    }

    /** An address inside another may have a "token=" or a password of its own. */
    private static boolean namesKey(String text) {
        for (String part : text.split("[?&;#/]")) {
            String[] said = part.split("=", 2);
            if (said.length > 1 && SECRET.matcher(said[0]).matches()) return true;
        }
        return PASSWORD.matcher(text).find();
    }

    /** Words, years and "S01E05" change little between small letters, capitals and digits; what a machine has rolled does so all the time. */
    private static boolean isKey(String word) {
        int length = word.length(), changes = 0;
        if (length < SHORTEST_KEY || !word.matches("[A-Za-z0-9]+")) return false;
        boolean digits = word.matches(".*\\d.*"), letters = word.matches(".*[A-Za-z].*");
        for (int i = 1; i < length; i++) if (sort(word.charAt(i)) != sort(word.charAt(i - 1))) changes++;
        if (digits && letters && word.matches("[0-9a-f]{16,}|[0-9A-F]{16,}")) return true;
        return changes * 10 >= (length - 1) * (digits && length >= LONG ? 2 : 4);
    }

    private static int sort(char c) {
        return c <= '9' ? 0 : c <= 'Z' ? 1 : 2;
    }

    private static boolean namesHome(String text, Pattern numbers) {
        for (Matcher m = numbers.matcher(text); m.find(); ) if (PrivateAddress.isHome("http://" + m.group().replace('-', '.') + "/")) return true;
        return false;
    }

    /** What stands behind the percent signs, also when they were written twice. */
    private static String plain(String part) {
        String plain = part;
        try {
            for (int i = 0; i < 2; i++) plain = URLDecoder.decode(plain, StandardCharsets.UTF_8.name());
        } catch (IllegalArgumentException | java.io.UnsupportedEncodingException e) {
            // As far as it goes.
        }
        return plain;
    }
}
