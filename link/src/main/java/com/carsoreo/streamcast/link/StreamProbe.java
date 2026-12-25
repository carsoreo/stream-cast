package com.carsoreo.streamcast.link;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether a stream would play on the TV: asks for the playlist, the key and a piece of the picture with the headers the TV gets.
 * A page still asks for the playlist of a channel that is long over, so that alone says little.
 */
public final class StreamProbe {

    private static final int LARGEST_PLAYLIST = 4 << 20;
    private static final int SOME_BYTES = 2_048;
    private static final int QUALITIES = 3;
    private static final int LONGEST_WAIT_MS = 12_000;
    private static final long GIVE_UP_MS = 40_000;
    private static final Pattern DURATION = Pattern.compile("#EXT-X-TARGETDURATION:\\s*(\\d{1,4})");
    private static final Pattern KEY = Pattern.compile("(?m)^#EXT-X-KEY:(.*)$");
    private static final Pattern URI = Pattern.compile("URI=\"([^\"]+)\"");
    private static final Pattern LENGTH = Pattern.compile("#EXTINF:\\s*(\\d{1,6}(?:\\.\\d{1,9})?)");
    private static final Pattern HEIGHT = Pattern.compile("RESOLUTION=\\d{1,5}x(\\d{1,5})");
    private static final Pattern DASH_HEIGHT = Pattern.compile("\\sheight=[\"'](\\d{1,5})[\"']");
    private static final Pattern DASH_LIVE = Pattern.compile("\\stype=[\"']dynamic[\"']");
    private static final Pattern DASH_LENGTH = Pattern.compile("mediaPresentationDuration=[\"']PT(?:(\\d{1,4})H)?(?:(\\d{1,5})M)?(?:(\\d{1,6}(?:\\.\\d{1,9})?)S)?");

    /** What a look at a stream has shown. */
    public static final class Facts {
        /** Null when it plays, else a few words. */
        public String problem;
        public boolean live;
        /** Lines of the best picture, 0 when not known. */
        public int height;
        /** How long it is in milliseconds, 0 for a live one and when not known. */
        public long ms;
    }

    private final Facts facts = new Facts();
    private final Stream stream;
    private final Fetch.Headers headers;
    private final BooleanSupplier stopped;
    private final long since = System.nanoTime();
    private String why = "no playlist";

    /** @param page where the stream was found */
    private StreamProbe(Stream stream, String page, BooleanSupplier stopped) {
        this.stream = stream;
        this.stopped = stopped;
        boolean atHome = PrivateAddress.isHome(page);
        Fetch.Headers own = Fetch.with(stream);
        headers = new Fetch.Headers() {
            /** Asked for every address, also those it is redirected to. A page out there has no business with what is in this home. */
            @Override
            public Map<String, String> forUrl(String url) {
                if (!atHome && PrivateAddress.isHome(url)) throw new IllegalArgumentException("an address at home");
                return own.forUrl(url);
            }

            @Override
            public void received(String url, Map<String, List<String>> headers) {
                own.received(url, headers);
            }
        };
    }

    static boolean plays(Stream stream, String page, BooleanSupplier stopped) {
        return look(stream, page, stopped).problem == null;
    }

    /** Takes some seconds, for a live stream as long as a piece of it lasts. Not in the main thread. */
    public static Facts look(Stream stream, String page, BooleanSupplier stopped) {
        StreamProbe probe = new StreamProbe(stream, page, stopped);
        probe.facts.problem = probe.problem();
        return probe.facts;
    }

    private String problem() {
        try {
            switch (stream.kind) {
                case HLS:
                    return hls(stream.url) ? null : why;
                case DASH:
                    return dash(text(stream.url).text);
                default:
                    // Its address did not show that it is a list. The TV finds out in the same way.
                    if (new String(start(stream.url), java.nio.charset.StandardCharsets.ISO_8859_1).startsWith("#EXTM3U")) return hls(stream.url) ? null : why;
                    return isPicture(stream.url) ? null : "a page, no picture";
            }
        } catch (IOException | RuntimeException e) {          // addresses in a playlist can be anything
            String said = e.getMessage();
            return said != null && said.startsWith("status ") ? said : e.getClass().getSimpleName();
        }
    }

    private String dash(String manifest) {
        if (!manifest.contains("MPD")) return "no manifest";
        if (manifest.contains("ContentProtection")) return "protected";
        facts.live = DASH_LIVE.matcher(manifest).find();
        facts.height = highest(DASH_HEIGHT, manifest);
        Matcher m = DASH_LENGTH.matcher(manifest);
        if (!facts.live && m.find()) facts.ms = Math.round((number(m.group(1)) * 3_600 + number(m.group(2)) * 60 + number(m.group(3))) * 1_000);
        return null;
    }

    private static double number(String text) {
        return text == null ? 0 : Double.parseDouble(text);
    }

    private static int highest(Pattern height, String text) {
        int most = 0;
        for (Matcher m = height.matcher(text); m.find(); ) most = Math.max(most, Integer.parseInt(m.group(1)));
        return most;
    }

    private static final class Text {
        String url;
        String text;
    }

    private boolean hls(String url) throws IOException {
        Text list = text(url);
        if (!Playlist.isMaster(list.text)) return segments(list);
        facts.height = highest(HEIGHT, list.text);
        int tried = 0;
        for (String quality : links(list)) {
            if (tried++ == QUALITIES) break;
            try {
                if (segments(text(quality))) return true;
            } catch (IOException e) {
                why = String.valueOf(e.getMessage()).startsWith("status ") ? e.getMessage() : e.getClass().getSimpleName();
            }
        }
        return false;
    }

    private boolean segments(Text list) throws IOException {
        why = "no playlist";
        if (!Playlist.isHls(list.text)) return false;
        why = "protected, or no key";
        if (!hasKey(list)) return false;
        why = "no picture";
        List<String> pieces = links(list);
        if (pieces.isEmpty()) return false;
        boolean whole = list.text.contains("#EXT-X-ENDLIST");
        facts.live = !whole;
        double length = 0;
        for (Matcher m = LENGTH.matcher(list.text); whole && m.find(); ) length += Double.parseDouble(m.group(1));
        facts.ms = Math.round(length * 1_000);
        // The first of a live stream may be gone the next moment.
        if (!isPicture(pieces.get(whole ? 0 : pieces.size() - 1))) return false;
        return whole || goesOn(list, pieces);
    }

    /** A channel that is over often leaves its last playlist behind. */
    private boolean goesOn(Text list, List<String> pieces) throws IOException {
        Matcher m = DURATION.matcher(list.text);
        int seconds = m.find() ? Integer.parseInt(m.group(1)) : 6;
        // A new piece is due after one duration; twice, as some come late.
        for (int i = 0; i < 2; i++) {
            pause(Math.min(LONGEST_WAIT_MS, Math.max(1, seconds) * 1_000 + 500));
            Text now = text(list.url);
            if (now.text.contains("#EXT-X-ENDLIST")) return true;          // just over, or a film after all
            if (!sequence(now.text).equals(sequence(list.text)) || links(now).size() != pieces.size() || !name(links(now)).equals(name(pieces))) return true;
        }
        why = "stands still";
        return false;
    }

    private static String sequence(String text) {
        int at = text.indexOf("#EXT-X-MEDIA-SEQUENCE:");
        return at < 0 ? "" : text.substring(at, text.indexOf('\n', at) < 0 ? text.length() : text.indexOf('\n', at)).trim();
    }

    /** Without what is behind the "?": some links get a new token every time. */
    private static String name(List<String> pieces) {
        return pieces.isEmpty() ? "" : Urls.path(pieces.get(pieces.size() - 1));
    }

    /** False when it is protected, or when its key is not to be had. */
    private boolean hasKey(Text list) throws IOException {
        Matcher m = KEY.matcher(list.text);
        String last = null;
        while (m.find()) last = m.group(1);
        if (last == null || last.contains("METHOD=NONE")) return true;
        if (!last.contains("METHOD=AES-128") || last.contains("KEYFORMAT=") && !last.contains("KEYFORMAT=\"identity\"")) return false;
        Matcher uri = URI.matcher(last);
        if (!uri.find()) return false;
        String url = Urls.resolve(list.url, uri.group(1));
        return !Urls.isWeb(url) || start(url).length == 16;          // a key in the playlist itself is there
    }

    private static List<String> links(Text list) {
        List<String> links = new ArrayList<>();
        for (String line : list.text.split("\r?\n")) {
            String link = line.trim();
            if (link.isEmpty() || link.startsWith("#")) continue;
            String full = Urls.resolve(list.url, link);
            if (Urls.isWeb(full)) links.add(full);
        }
        return links;
    }

    /** Something, and not a page that says it is gone. The content type is no help: many sites call their video a picture or a script. */
    private boolean isPicture(String url) throws IOException {
        byte[] start = start(url);
        String text = new String(start, 0, Math.min(start.length, 200), java.nio.charset.StandardCharsets.ISO_8859_1).trim().toLowerCase(Locale.ROOT);
        return start.length > 0 && !text.startsWith("<!doctype") && !text.startsWith("<html") && !text.startsWith("<?xml") && !text.startsWith("{\"");
    }

    /** Asks for no more than that, else a megabyte may be on its way before the connection is closed. A server that does not like this is asked as usual. */
    private byte[] start(String url) throws IOException {
        try (Fetch.Answer answer = get(url, "bytes=0-" + (SOME_BYTES - 1))) {
            return start(answer);
        } catch (IOException e) {
            if (!String.valueOf(e.getMessage()).startsWith("status ")) throw e;
        }
        try (Fetch.Answer answer = get(url, null)) {
            return start(answer);
        }
    }

    private byte[] start(Fetch.Answer answer) throws IOException {
        InputStream body = inTime(answer.body);
        byte[] all = new byte[SOME_BYTES];
        int n = 0;
        for (int more; n < all.length && (more = body.read(all, n, all.length - n)) >= 0; ) n += more;
        return java.util.Arrays.copyOf(all, n);
    }

    private Text text(String url) throws IOException {
        try (Fetch.Answer answer = get(url, null)) {
            Text text = new Text();
            text.url = answer.url;
            text.text = TvLink.read(inTime(answer.body), LARGEST_PLAYLIST);
            return text;
        }
    }

    private void inTime() throws IOException {
        if (stopped.getAsBoolean() || System.nanoTime() - since > GIVE_UP_MS * 1_000_000L) throw new IOException("stopped");
    }

    /** A server that sends a byte now and then would hold this for hours. */
    private InputStream inTime(InputStream body) {
        return new FilterInputStream(body) {
            @Override
            public int read(byte[] to, int at, int most) throws IOException {
                inTime();
                return super.read(to, at, most);
            }
        };
    }

    private Fetch.Answer get(String url, String range) throws IOException {
        inTime();
        Fetch.Answer answer = Fetch.get(url, headers, range);
        if (answer.status != 200 && answer.status != 206) {
            answer.close();
            throw new IOException("status " + answer.status);
        }
        return answer;
    }

    private void pause(int ms) throws IOException {
        for (int left = ms; left > 0; left -= 250) {
            if (stopped.getAsBoolean()) throw new IOException("stopped");
            try {
                Thread.sleep(Math.min(left, 250));
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
        }
    }
}
