package com.carsoreo.streamcast.link;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * What the pages in the list say about each other's words. One has "Premier League" under "Football", so on another "Premier League" is
 * football too, unless a third says something else. The app itself knows no league.
 */
final class Said {

    private final Map<String, Set<String>> sports = new HashMap<>();
    /** By way, as every pair is asked for. */
    private final Map<OnNow.Way, Set<String>> known = new HashMap<>();
    /** Headings with two sides under them. */
    private final Set<String> headings = new HashSet<>();
    /** Those that surely have two sides. */
    private final Set<String> matches = new HashSet<>();

    Said(Collection<OnNow.Way> ways) {
        for (OnNow.Way way : ways) {
            for (String topic : way.topics) if (way.title.certain) headings.add(Title.topicKey(topic));
            if (way.sports.size() != 1) continue;
            for (String topic : way.topics) {
                Set<String> besides = Sport.besides(Title.words(Title.topicKey(topic)));
                // "Premier League Football" says it by itself; "English Football" says nothing about "English", nor "Group C" about any other Group C.
                if (Title.telling(String.join(" ", besides)).isEmpty() || !Title.settingApart(besides).isEmpty() || !Sport.in(topic).isEmpty() && !Sport.isCompetition(String.join(" ", besides))) continue;
                sports.computeIfAbsent(key(topic), k -> new TreeSet<>()).addAll(way.sports);
            }
        }
        for (OnNow.Way way : ways) if (certain(way)) matches.add(way.title.sides());
    }

    private static String key(String topic) {
        List<String> words = Title.words(Title.topicKey(topic));
        Set<String> besides = Sport.besides(words);
        words.removeIf(word -> !besides.contains(word));
        return String.join(" ", words);
    }

    /** By its own words, or else by those of others that agree. */
    Set<String> sports(OnNow.Way way) {
        return way.sports.isEmpty() ? known.computeIfAbsent(way, this::look) : way.sports;
    }

    private Set<String> look(OnNow.Way way) {
        Set<String> all = new TreeSet<>();
        for (String topic : way.topics) all.addAll(sports.getOrDefault(key(topic), Set.of()));
        return all.size() == 1 ? all : Set.of();
    }

    /** "North at South" is a match where a sport is named, and may be a concert elsewhere. */
    boolean certain(OnNow.Way way) {
        return way.title.certain || way.title.at && !sports(way).isEmpty();
    }

    /** A page is sure that these two play each other. */
    boolean isMatch(OnNow.Way way) {
        return matches.contains(way.title.sides());
    }

    /** @param key see {@link Title#topicKey} */
    boolean isHeading(String key) {
        return headings.contains(key);
    }
}
