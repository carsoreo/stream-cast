package com.carsoreo.streamcast.link;

import java.io.Closeable;
import java.io.IOException;
import java.io.PushbackInputStream;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Passes a stream on to the TV: the phone asks the site, with the page's headers, and the playlists point back to the phone.
 * An address is /secret/host-number/path, so links that are relative to a playlist need no rewriting.
 */
public final class Relay implements Closeable {

    private static final int LARGEST_PLAYLIST = 8 << 20;

    private final HttpServer server;
    private final String own;
    private final String secret = Pairing.secret();
    /** Only what a playlist named can be asked for: this is no way into the rest of the network. */
    private final List<String> origins = new ArrayList<>();
    private volatile Fetch.Headers headers;
    /** The phone's address that the TV was given. */
    public final InetAddress address;

    /** @param own the phone's address as the TV reaches it */
    public Relay(InetAddress own) throws IOException {
        address = own;
        server = new HttpServer(new InetSocketAddress(own, 0), this::handle);
        String host = own.getHostAddress();
        this.own = "http://" + (own instanceof Inet6Address ? "[" + host + "]" : host) + ":" + server.port() + "/" + secret + "/";
    }

    /** The same stream, but by way of the phone. The TV needs no headers for it. */
    public Stream through(Stream stream, Fetch.Headers headers) {
        synchronized (origins) {
            origins.clear();
        }
        this.headers = headers;
        return new Stream(stream.id, link(stream.url), stream.kind, stream.title, Map.of(), Map.of());
    }

    String link(String url) {
        String origin = Urls.origin(url);
        int number;
        synchronized (origins) {
            number = origins.indexOf(origin);
            if (number < 0) {
                number = origins.size();
                origins.add(origin);
            }
        }
        return own + number + Urls.pathAndQuery(url);
    }

    /** What an address of this relay stands for, or null. */
    String target(String asked) {
        String start = "/" + secret + "/";
        if (!Pairing.same(start, asked.substring(0, Math.min(start.length(), asked.length())))) return null;
        String rest = asked.substring(start.length());
        int slash = rest.indexOf('/');
        if (slash < 1 || !rest.substring(0, slash).matches("\\d{1,4}")) return null;
        int number = Integer.parseInt(rest.substring(0, slash));
        synchronized (origins) {
            return number < origins.size() ? origins.get(number) + rest.substring(slash) : null;
        }
    }

    private void handle(HttpServer.Request request, HttpServer.Reply reply) throws IOException {
        String url = target(request.target);
        if (url == null || !request.method.equals("GET")) {
            reply.send(404, "text/plain", new byte[0]);
            return;
        }
        Fetch.Answer answer;
        try {
            answer = Fetch.get(url, headers, request.headers.get("Range"));
        } catch (IOException e) {
            reply.send(502, "text/plain", new byte[0]);
            return;
        }
        try (answer) {
            pass(url, answer, reply);
        }
    }

    private void pass(String asked, Fetch.Answer answer, HttpServer.Reply reply) throws IOException {
        String type = answer.header("Content-Type");
        Map<String, String> passed = new TreeMap<>();
        passed.put("Content-Type", type == null ? "application/octet-stream" : type);
        for (String name : new String[]{"Content-Range", "Accept-Ranges"}) if (answer.header(name) != null) passed.put(name, answer.header(name));

        PushbackInputStream body = new PushbackInputStream(answer.body, 16);
        Media.Kind kind = Media.byType(type);
        if (kind == Media.Kind.NONE) kind = Media.byUrl(answer.url);
        if (kind == Media.Kind.NONE || kind == Media.Kind.HLS) kind = looksLikeHls(body) ? Media.Kind.HLS : Media.Kind.NONE;
        if (answer.status == 200 && kind == Media.Kind.DASH && !answer.url.equals(asked)) {
            // Relative links count from where the manifest is in the end: the TV has to know that place.
            reply.stream(302, Map.of("Location", link(answer.url)), body, 0);
        } else if (answer.status == 200 && (kind == Media.Kind.HLS || kind == Media.Kind.DASH)) {
            String text = TvLink.read(body, LARGEST_PLAYLIST);
            text = kind == Media.Kind.HLS ? Playlist.rewriteHls(text, answer.url, this::link) : Playlist.rewriteDash(text, answer.url, this::link);
            reply.send(200, passed.get("Content-Type"), text.getBytes(StandardCharsets.UTF_8));
        } else {
            reply.stream(answer.status, passed, body, answer.length);
        }
    }

    private static boolean looksLikeHls(PushbackInputStream in) throws IOException {
        byte[] start = new byte[10];
        int n = 0;
        while (n < start.length) {
            int more = in.read(start, n, start.length - n);
            if (more < 0) break;
            n += more;
        }
        if (n > 0) in.unread(start, 0, n);
        return Playlist.isHls(new String(start, 0, n, StandardCharsets.UTF_8));
    }

    @Override
    public void close() {
        server.close();
    }
}
