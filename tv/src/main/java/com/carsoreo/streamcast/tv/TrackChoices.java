package com.carsoreo.streamcast.tv;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;

import com.carsoreo.streamcast.link.Choice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** What can be chosen about a stream, and what was. Outlives a new link, whose tracks are others to the player. */
final class TrackChoices {

    /** Enough for any list that somebody would go through with a remote. */
    private static final int MOST = 40;

    private static final class Entry {
        final String id;
        String name;
        final TrackGroup group;
        /** All of one sound in several bitrates, or a single picture. */
        final List<Integer> tracks;
        final Format format;
        final boolean selected;

        Entry(String id, String name, Tracks.Group group, List<Integer> tracks) {
            this.id = id.length() > 200 ? id.substring(0, 200) : id;
            this.name = name;
            this.group = group.getMediaTrackGroup();
            this.tracks = tracks;
            format = group.getTrackFormat(tracks.get(0));
            boolean on = group.getType() == C.TRACK_TYPE_AUDIO && group.isSelected();
            for (int track : tracks) on |= group.isTrackSelected(track);
            selected = on;
        }
    }

    private List<Entry> audio = List.of(), subtitles = List.of(), quality = List.of();
    /** Captions that the playlist says nothing about: the player always offers them, and mostly there are none. */
    private Entry unsaid;
    private boolean unsaidThere;
    /** By kind; without an entry it is as the stream wants it. */
    private final Map<String, Choice.Option> chosen = new HashMap<>();

    /** Between two links there are no tracks for a moment; the list stays. */
    void tracks(Tracks tracks) {
        if (tracks.isEmpty()) return;
        audio = new ArrayList<>();
        subtitles = new ArrayList<>();
        quality = new ArrayList<>();
        unsaid = null;
        for (Tracks.Group group : tracks.getGroups()) {
            List<Integer> plays = new ArrayList<>();
            for (int i = 0; i < group.length; i++) if (group.isTrackSupported(i)) plays.add(i);
            if (plays.isEmpty()) continue;
            if (group.getType() == C.TRACK_TYPE_AUDIO) plays = best(group, plays);
            Format format = group.getTrackFormat(plays.get(0));
            switch (group.getType()) {
                case C.TRACK_TYPE_AUDIO:
                    audio.add(new Entry(id(format) + "|" + format.channelCount, spoken(format), group, plays));
                    break;
                case C.TRACK_TYPE_TEXT:
                    for (int i : plays) {
                        Format text = group.getTrackFormat(i);
                        if (isUnsaid(text)) unsaid = new Entry("captions", "Captions", group, List.of(i));
                        else subtitles.add(new Entry(id(text) + "|" + text.selectionFlags, spoken(text), group, List.of(i)));
                    }
                    break;
                case C.TRACK_TYPE_VIDEO:
                    for (int i : plays) {
                        Format picture = group.getTrackFormat(i);
                        quality.add(new Entry(picture.width + "x" + picture.height + "|" + picture.frameRate + "|" + picture.bitrate, size(picture), group, List.of(i)));
                    }
                    break;
                default:
            }
        }
        quality.sort((a, b) -> a.format.height != b.format.height ? b.format.height - a.format.height : b.format.bitrate - a.format.bitrate);
        audio = told(audio);
        subtitles = told(subtitles);
        quality = told(quality);
    }

    /** One name may stand for a sound in stereo and in 5.1: the one with the most channels. The player can only change among those of one kind. */
    private static List<Integer> best(Tracks.Group group, List<Integer> plays) {
        Format best = group.getTrackFormat(plays.get(0));
        for (int i : plays) if (group.getTrackFormat(i).channelCount > best.channelCount) best = group.getTrackFormat(i);
        List<Integer> same = new ArrayList<>();
        for (int i : plays) {
            Format format = group.getTrackFormat(i);
            if (format.channelCount == best.channelCount && Objects.equals(format.sampleMimeType, best.sampleMimeType)) same.add(i);
        }
        return same;
    }

    private static String id(Format format) {
        return format.language + "|" + format.label + "|" + format.roleFlags;
    }

    private static boolean isUnsaid(Format format) {
        return format.language == null && format.label == null
                && (MimeTypes.APPLICATION_CEA608.equals(format.sampleMimeType) || MimeTypes.APPLICATION_CEA608.equals(format.codecs));
    }

    /** Those captions are read along unseen; once there are words in them, they are worth a line. True when that is news. */
    boolean captions() {
        if (unsaidThere || unsaid == null) return false;
        unsaidThere = true;
        return true;
    }

    /** Whether what the player reads is meant to be seen. */
    boolean subtitlesShown() {
        Choice.Option option = chosen.get(Choice.SUBTITLES);
        return option == null ? unsaid == null || !unsaid.selected : !option.id.equals(Choice.OFF);
    }

    /** False when there is no such option. */
    boolean choose(String kind, String id) {
        Choice choice = Choice.of(list(), kind);
        if (choice == null) return false;
        for (Choice.Option option : choice.options) {
            if (!option.id.equals(id)) continue;
            chosen.put(kind, option);
            return true;
        }
        return false;
    }

    /** Only kinds with a choice. */
    List<Choice> list() {
        List<Choice> list = new ArrayList<>();
        List<Entry> texts = new ArrayList<>(subtitles);
        if (unsaid != null && unsaidThere) texts.add(unsaid);
        Choice.Option text = chosen.get(Choice.SUBTITLES), picture = chosen.get(Choice.QUALITY);
        if (!texts.isEmpty()) {
            Entry on = text != null ? find(texts, text) : selected(subtitles);
            list.add(new Choice(Choice.SUBTITLES, options(new Choice.Option(Choice.OFF, "Off"), texts), on == null ? Choice.OFF : on.id));
        }
        if (audio.size() > 1) {
            Entry on = chosen.containsKey(Choice.AUDIO) ? find(audio, chosen.get(Choice.AUDIO)) : null;
            if (on == null) on = selected(audio);
            list.add(new Choice(Choice.AUDIO, options(null, audio), on == null ? "" : on.id));
        }
        if (quality.size() > 1) {
            Entry on = picture == null ? null : find(quality, picture);
            list.add(new Choice(Choice.QUALITY, options(new Choice.Option(Choice.AUTO, "Auto"), quality), on == null ? Choice.AUTO : on.id));
        }
        return list;
    }

    private static List<Choice.Option> options(Choice.Option first, List<Entry> entries) {
        List<Choice.Option> options = new ArrayList<>();
        if (first != null) options.add(first);
        for (Entry entry : entries) options.add(new Choice.Option(entry.id, entry.name));
        return options;
    }

    private static Entry selected(List<Entry> entries) {
        for (Entry entry : entries) if (entry.selected) return entry;
        return null;
    }

    /** With a new link a bitrate may be a little different: then the name counts. */
    private static Entry find(List<Entry> entries, Choice.Option option) {
        for (Entry entry : entries) if (entry.id.equals(option.id)) return entry;
        for (Entry entry : entries) if (entry.name.equals(option.name)) return entry;
        return null;
    }

    /** The player's settings for what was chosen. */
    TrackSelectionParameters apply(TrackSelectionParameters before) {
        TrackSelectionParameters.Builder now = before.buildUpon().clearOverridesOfType(C.TRACK_TYPE_AUDIO).clearOverridesOfType(C.TRACK_TYPE_TEXT).clearOverridesOfType(C.TRACK_TYPE_VIDEO);
        Choice.Option text = chosen.get(Choice.SUBTITLES);
        now.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, text != null && text.id.equals(Choice.OFF));
        List<Entry> texts = new ArrayList<>(subtitles);
        if (unsaid != null) texts.add(unsaid);
        Entry read = text != null ? find(texts, text) : selected(subtitles) == null ? unsaid : null;
        if (read != null) now.addOverride(new TrackSelectionOverride(read.group, read.tracks));
        if (chosen.containsKey(Choice.AUDIO)) override(now, find(audio, chosen.get(Choice.AUDIO)));
        if (chosen.containsKey(Choice.QUALITY)) override(now, find(quality, chosen.get(Choice.QUALITY)));
        return now.build();
    }

    private static void override(TrackSelectionParameters.Builder now, Entry entry) {
        if (entry != null) now.addOverride(new TrackSelectionOverride(entry.group, entry.tracks));
    }

    // Names

    /** The stream's own word for it, or else the language. */
    static String spoken(Format format) {
        String name = format.label != null && !format.label.trim().isEmpty() ? format.label.trim() : language(format.language);
        String more = (format.roleFlags & C.ROLE_FLAG_DESCRIBES_VIDEO) != 0 ? "Audio description"
                : (format.roleFlags & C.ROLE_FLAG_COMMENTARY) != 0 ? "Commentary"
                : (format.roleFlags & (C.ROLE_FLAG_CAPTION | C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND)) != 0 ? "CC"
                : (format.selectionFlags & C.SELECTION_FLAG_FORCED) != 0 ? "Forced" : "";
        if (name.isEmpty()) return more;
        return more.isEmpty() || name.toLowerCase(Locale.ROOT).contains(more.toLowerCase(Locale.ROOT)) ? name : name + "  ·  " + more;
    }

    private static String language(String code) {
        if (code == null || code.isEmpty() || code.equals(C.LANGUAGE_UNDETERMINED)) return "";
        String name = Locale.forLanguageTag(code).getDisplayName(Locale.ENGLISH);
        return name.isEmpty() ? code : name;
    }

    /** "1080p" also for a film in cinema format, whose picture has fewer lines. */
    static String size(Format format) {
        if (format.height <= 0) return "";
        int lines = format.width <= 0 ? format.height : format.width < format.height ? format.width : Math.max(format.height, Math.round(format.width * 9 / 16f));
        return lines + "p" + (format.frameRate >= 48 ? Math.round(format.frameRate) : "");
    }

    /** Makes the names say what is different: the channels, the bitrate, or at last a number. */
    private static List<Entry> told(List<Entry> all) {
        List<Entry> entries = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (Entry entry : all) if (ids.add(entry.id) && entries.size() < MOST) entries.add(entry);
        for (Entry entry : alike(entries)) {
            Format format = entry.format;
            String more = format.width > 0 || format.height > 0 || format.channelCount <= 0 ? bitrate(format.bitrate)
                    : format.channelCount == 1 ? "Mono" : format.channelCount == 2 ? "Stereo" : format.channelCount == 6 ? "5.1" : format.channelCount == 8 ? "7.1" : format.channelCount + " channels";
            if (!more.isEmpty()) entry.name = entry.name.isEmpty() ? more : entry.name + "  ·  " + more;
        }
        Set<Entry> still = alike(entries);
        int n = 0;
        for (Entry entry : entries) {
            n++;
            if (still.contains(entry)) entry.name = entry.name.isEmpty() ? "Track " + n : entry.name + "  ·  " + n;
        }
        return entries;
    }

    private static Set<Entry> alike(List<Entry> entries) {
        Set<Entry> alike = new HashSet<>();
        for (Entry entry : entries) {
            if (entry.name.isEmpty() || Collections.frequency(names(entries), entry.name) > 1) alike.add(entry);
        }
        return alike;
    }

    private static List<String> names(List<Entry> entries) {
        List<String> names = new ArrayList<>();
        for (Entry entry : entries) names.add(entry.name);
        return names;
    }

    private static String bitrate(int bits) {
        return bits <= 0 ? "" : bits < 1_000_000 ? bits / 1_000 + " kbit/s" : String.format(Locale.ROOT, "%.1f Mbit/s", bits / 1_000_000f);
    }
}
