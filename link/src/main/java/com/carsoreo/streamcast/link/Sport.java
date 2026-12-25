package com.carsoreo.streamcast.link;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** The sports that have the same clubs, schools or countries, in the words that headings use for them. "ice hockey" and "field hockey" are two. */
final class Sport {

    /** Different words for one. Football is not soccer: that depends on who says it. */
    private static final Map<String, String> NAMES = new HashMap<>();
    /** Words in front that make it another sport. */
    private static final Map<String, Set<String>> KINDS = Map.of(
            "football", Set.of("american", "australian", "aussie", "gaelic", "canadian", "flag", "arena", "table", "beach", "indoor"),
            "soccer", Set.of("table", "beach", "indoor"),
            "hockey", Set.of("ice", "field", "roller", "inline", "ball", "street"),
            "tennis", Set.of("table", "beach"),
            "volleyball", Set.of("beach"),
            "handball", Set.of("beach"),
            "rugby", Set.of("wheelchair", "touch"),
            "basketball", Set.of("wheelchair"));
    /** The two codes of rugby. */
    private static final Set<String> CODES = Set.of("league", "union");
    private static final Set<String> COMPETITION = Set.of("league", "liga", "ligue", "lega", "cup", "copa", "coppa", "coupe", "pokal", "championship", "championships", "bundesliga", "eredivisie", "serie", "division",
            "trophy", "tournament", "playoffs", "playoff", "qualifier", "qualifiers", "friendly", "friendlies");

    static {
        for (String same : new String[]{"football", "soccer futbol futebol fussball fußball calcio voetbal", "basketball basket baloncesto basquete", "baseball beisbol", "softball", "hockey", "handball balonmano",
                "volleyball voleibol", "rugby", "cricket", "tennis tenis", "badminton", "lacrosse", "netball", "polo", "wrestling", "boxing", "mma", "darts", "snooker"}) {
            for (String word : same.split(" ")) NAMES.put(word, same.split(" ")[0]);
        }
    }

    private Sport() {
    }

    /** Those named in a text: "Rugby Union" is "union rugby", so that the last word is always the sport. */
    static Set<String> in(String text) {
        List<String> words = Title.words(text);
        Set<String> all = new TreeSet<>();
        for (int i = 0; i < words.size(); i++) {
            String sport = NAMES.get(words.get(i)), before = i == 0 ? "" : words.get(i - 1), after = i + 1 == words.size() ? "" : words.get(i + 1);
            if (sport == null) continue;
            if (KINDS.getOrDefault(sport, Set.of()).contains(before)) all.add((before.equals("aussie") ? "australian" : before) + " " + sport);
            else if (sport.equals("rugby") && CODES.contains(after)) all.add(after + " " + sport);
            else all.add(sport);
        }
        return all;
    }

    /** One may be the other: "hockey" does not say which. */
    private static boolean fit(String a, String b) {
        return a.equals(b) || a.endsWith(" " + b) || b.endsWith(" " + a);
    }

    /** Whether nothing speaks against two pages meaning the same. */
    static boolean fit(Set<String> a, Set<String> b) {
        return allFit(a, b) || allFit(b, a);
    }

    private static boolean allFit(Set<String> some, Set<String> others) {
        return some.stream().allMatch(one -> others.stream().anyMatch(other -> fit(one, other)));
    }

    /** What is left without the words for the sport: "college" of "College Football", nothing of "Ice Hockey". */
    static Set<String> besides(Collection<String> words) {
        Set<String> rest = new TreeSet<>(words);
        List<String> kinds = new ArrayList<>();
        for (String word : words) {
            if (NAMES.containsKey(word)) kinds.addAll(KINDS.getOrDefault(NAMES.get(word), Set.of()));
            if (word.equals("rugby")) kinds.addAll(CODES);
        }
        rest.removeIf(word -> NAMES.containsKey(word) || kinds.contains(word));
        return rest;
    }

    /** A league, a cup and the like, or a sport. */
    static boolean isCompetition(String text) {
        List<String> words = Title.words(text);
        return words.stream().anyMatch(COMPETITION::contains) || !in(text).isEmpty();
    }
}
