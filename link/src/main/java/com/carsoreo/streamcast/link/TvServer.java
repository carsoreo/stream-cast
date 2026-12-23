package com.carsoreo.streamcast.link;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/** The TV's side of the protocol in the README. */
public final class TvServer implements Closeable {

    /** Called in the server's threads. */
    public interface Tv {
        /** @param again the same stream with a new link: go on where it was */
        void play(Stream stream, boolean again, boolean relayed);

        /** @param what "pause", "resume", "stop", "live", "seek" or "nolink" */
        void command(String what, long ms);

        /** The code to show, or null to take it away. */
        void showCode(String code);
    }

    public static final int PORT = 47810;
    public static final int PROTOCOL = 1;
    /** For mDNS */
    public static final String SERVICE_TYPE = "_streamcast._tcp.";
    private static final long LONGEST_WAIT_MS = 25_000;
    private static final int LARGEST_FROM_STRANGERS = 1_000;

    private final HttpServer server;
    private final String id;
    private final String name;
    private final Pairing pairing;
    private final TvState state;
    private final Tv tv;

    /** @param at usually {@link #PORT} on every address of the TV */
    public TvServer(InetSocketAddress at, String id, String name, Pairing pairing, TvState state, Tv tv) throws IOException {
        this.id = id;
        this.name = name;
        this.pairing = pairing;
        this.state = state;
        this.tv = tv;
        server = new HttpServer(at, this::handle);
    }

    public int port() {
        return server.port();
    }

    @Override
    public void close() {
        server.close();
    }

    private void handle(HttpServer.Request request, HttpServer.Reply reply) throws IOException {
        // Pages in a browser at home can reach the TV too. They send an Origin, or a name instead of a number as the host.
        if (request.headers.containsKey("Origin") || !PrivateAddress.isHostHeader(request.headers.get("Host"))) {
            refuse(reply, 403, "browser");
            return;
        }
        String authorization = request.headers.getOrDefault("Authorization", "");
        boolean paired = authorization.startsWith("Bearer ") && pairing.knows(authorization.substring(7));
        if (!paired && request.body.length > LARGEST_FROM_STRANGERS) {
            refuse(reply, 403, "pair");
            return;
        }
        JSONObject body;
        try {
            body = request.body.length == 0 ? new JSONObject() : new JSONObject(new String(request.body, StandardCharsets.UTF_8));
        } catch (JSONException | StackOverflowError e) {          // the parser calls itself for every bracket
            refuse(reply, 400, "json");
            return;
        }
        String route = request.method + " " + request.path();
        long now = System.currentTimeMillis();
        switch (route) {
            case "GET /hello":
                ok(reply, new JSONObject().put("app", "stream-cast").put("protocol", PROTOCOL).put("id", id).put("name", name)
                        .put("proofs", new JSONArray(pairing.proofs(request.query("nonce")))));
                return;
            case "POST /pair/start":
                String code = pairing.begin(now);
                if (code == null) {
                    refuse(reply, 429, "wait");
                } else {
                    tv.showCode(code);
                    ok(reply, new JSONObject());
                }
                return;
            case "POST /pair":
                String token = pairing.finish(body.optString("code"), now);
                if (token != null || pairing.code(now) == null) tv.showCode(null);
                if (token == null) refuse(reply, 403, "code");
                else ok(reply, new JSONObject().put("token", token));
                return;
            default:
        }
        if (!paired) {
            refuse(reply, 403, "pair");          // not 401: HttpURLConnection has ideas of its own about that one
            return;
        }
        switch (route) {
            case "GET /state":
                ok(reply, state.after(number(request.query("after")), Math.min(number(request.query("wait")) * 1_000, LONGEST_WAIT_MS)));
                return;
            case "POST /play":
                Stream stream;
                try {
                    stream = Stream.parse(body.getJSONObject("stream"));
                } catch (JSONException e) {
                    refuse(reply, 400, "stream");
                    return;
                }
                boolean again = body.optBoolean("again");
                if (again && !state.plays(stream.id)) {
                    refuse(reply, 409, "stopped");          // meanwhile somebody pressed Back, or another stream is on
                    return;
                }
                tv.play(stream, again, body.optBoolean("relayed"));
                ok(reply, new JSONObject());
                return;
            case "POST /command":
                String what = body.optString("do");
                if (!what.matches("pause|resume|stop|live|seek|nolink")) {
                    refuse(reply, 400, "command");
                    return;
                }
                tv.command(what, Math.max(0, body.optLong("ms")));
                ok(reply, new JSONObject());
                return;
            default:
                refuse(reply, 404, "path");
        }
    }

    private static long number(String text) {
        return text != null && text.matches("\\d{1,15}") ? Long.parseLong(text) : 0;
    }

    private static void ok(HttpServer.Reply reply, JSONObject json) throws IOException {
        reply.send(200, "application/json", json.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void refuse(HttpServer.Reply reply, int status, String why) throws IOException {
        reply.send(status, "application/json", new JSONObject().put("error", why).toString().getBytes(StandardCharsets.UTF_8));
    }
}
