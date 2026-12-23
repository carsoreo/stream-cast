package com.carsoreo.streamcast.link;

import java.util.Locale;
import java.util.Set;

/** What a request is about, by its address or by the content type of the answer. */
public final class Media {

    public enum Kind {
        HLS, DASH, FILE, SEGMENT, KEY, NONE;

        /** Something that can be played by itself. */
        public boolean plays() {
            return this == HLS || this == DASH || this == FILE;
        }
    }

    private static final Set<String> FILES = Set.of("mp4", "m4v", "webm", "mkv", "mov", "avi", "3gp", "ogv", "mp3", "m4a", "aac", "ogg", "opus", "flac", "wav");
    private static final Set<String> SEGMENTS = Set.of("ts", "m4s", "m4f", "cmfv", "cmfa", "cmft");

    private Media() {
    }

    public static Kind byUrl(String url) {
        if (!Urls.isWeb(url)) return Kind.NONE;
        String extension = extension(url);
        switch (extension) {
            case "m3u8":
            case "m3u":
                return Kind.HLS;
            case "mpd":
                return Kind.DASH;
            case "key":
                return Kind.KEY;
            default:
                return FILES.contains(extension) ? Kind.FILE : SEGMENTS.contains(extension) ? Kind.SEGMENT : Kind.NONE;
        }
    }

    public static Kind byType(String contentType) {
        if (contentType == null) return Kind.NONE;
        String type = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (type.endsWith("mpegurl")) return Kind.HLS;           // application/vnd.apple.mpegurl, application/x-mpegurl, audio/mpegurl
        if (type.equals("application/dash+xml")) return Kind.DASH;
        if (type.equals("video/mp2t") || type.equals("video/iso.segment") || type.equals("audio/iso.segment")) return Kind.SEGMENT;
        return type.startsWith("video/") || type.startsWith("audio/") ? Kind.FILE : Kind.NONE;
    }

    /** Lower case, without the dot; empty when the last part of the path has none. */
    static String extension(String url) {
        String name = Urls.name(url);
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
