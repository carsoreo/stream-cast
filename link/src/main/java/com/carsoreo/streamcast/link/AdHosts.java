package com.carsoreo.streamcast.link;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Hosts that only serve advertising. A name counts for everything below it: "ads.example" also for "a.b.ads.example". */
public final class AdHosts {

    private final Set<String> names = new HashSet<>();

    /** @param lists a name in each line; also as in a hosts file, "0.0.0.0 ads.example". What follows a # is a comment. */
    public AdHosts(String... lists) {
        for (String list : lists) {
            // Without patterns: a list may have a hundred thousand lines.
            for (int start = 0, end; start < list.length(); start = end + 1) {
                end = list.indexOf('\n', start);
                if (end < 0) end = list.length();
                String line = list.substring(start, end);
                int comment = line.indexOf('#');
                if (comment >= 0) line = line.substring(0, comment);
                line = line.trim();
                String name = line.substring(Math.max(line.lastIndexOf(' '), line.lastIndexOf('\t')) + 1).toLowerCase(Locale.ROOT);
                if (name.indexOf('.') > 0 && !isNumber(name)) names.add(name);
            }
        }
    }

    private static boolean isNumber(String name) {
        for (int i = 0; i < name.length(); i++) if (name.charAt(i) != '.' && (name.charAt(i) < '0' || name.charAt(i) > '9')) return false;
        return true;
    }

    public int size() {
        return names.size();
    }

    public boolean has(String host) {
        for (String name = host; name.indexOf('.') > 0; name = name.substring(name.indexOf('.') + 1)) if (names.contains(name)) return true;
        return false;
    }
}
