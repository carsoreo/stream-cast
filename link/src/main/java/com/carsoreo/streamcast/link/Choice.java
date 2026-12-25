package com.carsoreo.streamcast.link;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** One thing about a stream that somebody can choose, such as its subtitles. The TV makes the list and its words, the phone only shows them. */
public final class Choice {

    public static final String SUBTITLES = "subtitles", AUDIO = "audio", QUALITY = "quality";
    /** The options that are no track. */
    public static final String OFF = "off", AUTO = "auto";
    static final int LONGEST_ID = 300;

    public static final class Option {
        /** The same one again when the stream comes with a new link. */
        public final String id;
        public final String name;

        public Option(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    public final String kind;
    public final List<Option> options;
    /** The id of the option that is on, or "". */
    public final String now;

    public Choice(String kind, List<Option> options, String now) {
        this.kind = kind;
        this.options = options;
        this.now = now;
    }

    /** What is on, or "". */
    public String nowName() {
        int at = at();
        return at < 0 ? "" : options.get(at).name;
    }

    /** Where in the list it is, or -1. */
    public int at() {
        for (int i = 0; i < options.size(); i++) if (options.get(i).id.equals(now)) return i;
        return -1;
    }

    public static Choice of(List<Choice> choices, String kind) {
        for (Choice choice : choices) if (choice.kind.equals(kind)) return choice;
        return null;
    }

    static boolean isKind(String kind) {
        return kind.equals(SUBTITLES) || kind.equals(AUDIO) || kind.equals(QUALITY);
    }

    public static JSONArray toJson(List<Choice> choices) {
        JSONArray all = new JSONArray();
        for (Choice choice : choices) {
            JSONArray options = new JSONArray();
            for (Option option : choice.options) options.put(new JSONObject().put("id", option.id).put("name", option.name));
            all.put(new JSONObject().put("kind", choice.kind).put("now", choice.now).put("options", options));
        }
        return all;
    }

    /** From the state of a TV; none from one that does not know this yet. What is not understood is left out. */
    public static List<Choice> parse(JSONArray json) {
        List<Choice> choices = new ArrayList<>();
        for (int i = 0; json != null && i < json.length(); i++) {
            JSONObject one = json.optJSONObject(i);
            JSONArray options = one == null ? null : one.optJSONArray("options");
            if (options == null || !isKind(one.optString("kind"))) continue;
            List<Option> read = new ArrayList<>();
            for (int o = 0; o < options.length(); o++) {
                JSONObject option = options.optJSONObject(o);
                if (option != null && !option.optString("id").isEmpty()) read.add(new Option(option.optString("id"), option.optString("name")));
            }
            if (read.size() > 1) choices.add(new Choice(one.optString("kind"), read, one.optString("now")));
        }
        return choices;
    }
}
