package com.carsoreo.streamcast.link;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** The phone's side of the protocol in the README. Every call waits for the answer. */
public final class TvLink {

    /** The TV answered, but with no. */
    public static final class Refused extends IOException {
        public final int status;
        /** One word, see the README. */
        public final String why;

        Refused(int status, String why) {
            super(status + " " + why);
            this.status = status;
            this.why = why;
        }

        public static boolean is(IOException error, String why) {
            return error instanceof Refused && ((Refused) error).why.equals(why);
        }
    }

    /** "192.168.1.50:47810" */
    public final String address;
    private final String token;

    /** @param token null before pairing */
    public TvLink(String address, String token) {
        this.address = address;
        this.token = token;
    }

    /** With "id", "name" and "paired": whether this is a TV that knows the token. The token itself is not sent. */
    public JSONObject hello() throws IOException {
        String nonce = Pairing.secret();
        JSONObject hello = call("GET", "/hello?nonce=" + nonce, null, 5_000);
        if (!"stream-cast".equals(hello.optString("app"))) throw new IOException("Not a TV with this app");
        JSONArray proofs = hello.optJSONArray("proofs");
        boolean paired = false;
        if (token != null && proofs != null) {
            String right = Pairing.proof(Pairing.hash(token), nonce);
            for (int i = 0; i < proofs.length(); i++) paired |= Pairing.same(right, proofs.optString(i));
        }
        return hello.put("paired", paired);
    }

    public void startPairing() throws IOException {
        call("POST", "/pair/start", new JSONObject(), 5_000);
    }

    /** The token for this phone. */
    public String pair(String code) throws IOException {
        return call("POST", "/pair", new JSONObject().put("code", code), 5_000).optString("token");
    }

    public void play(Stream stream, boolean again, boolean relayed) throws IOException {
        call("POST", "/play", new JSONObject().put("stream", stream.toJson()).put("again", again).put("relayed", relayed), 10_000);
    }

    public void command(String what, long ms) throws IOException {
        call("POST", "/command", new JSONObject().put("do", what).put("ms", ms), 5_000);
    }

    /** @param id of an option in the state, see {@link Choice} */
    public void choose(String kind, String id) throws IOException {
        call("POST", "/command", new JSONObject().put("do", "choose").put("kind", kind).put("id", id), 5_000);
    }

    /** Waits until something is different from the version seen last, at most so many seconds. */
    public JSONObject state(long seen, int waitSeconds) throws IOException {
        return call("GET", "/state?after=" + seen + "&wait=" + waitSeconds, null, waitSeconds * 1_000 + 8_000);
    }

    /** This phone's own address on the network of the TV. */
    public InetAddress ownAddress() throws IOException {
        try (DatagramSocket socket = new DatagramSocket()) {
            int colon = address.lastIndexOf(':');
            socket.connect(new InetSocketAddress(InetAddress.getByName(address.substring(0, colon)), Integer.parseInt(address.substring(colon + 1))));
            return socket.getLocalAddress();          // connecting such a socket sends nothing
        }
    }

    private JSONObject call(String method, String path, JSONObject body, int readMs) throws IOException {
        if (PrivateAddress.clean(address, TvServer.PORT) == null) throw new IOException("Not on the home network");
        HttpURLConnection connection = (HttpURLConnection) new URL("http://" + address + path).openConnection(Proxy.NO_PROXY);
        try {
            connection.setRequestMethod(method);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(4_000);
            connection.setReadTimeout(readMs);
            if (token != null && !path.startsWith("/hello")) connection.setRequestProperty("Authorization", "Bearer " + token);
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.getOutputStream().write(bytes);
            }
            int status = connection.getResponseCode();
            InputStream in = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            JSONObject answer;
            try {
                answer = new JSONObject(read(in, 1 << 20));
            } catch (JSONException e) {
                throw new IOException("Not an answer of this app");
            }
            if (status != 200) throw new Refused(status, answer.optString("error"));
            return answer;
        } finally {
            connection.disconnect();
        }
    }

    /** As text; at most so many bytes. */
    static String read(InputStream in, int most) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8_192];
        for (int n; in != null && (n = in.read(buffer)) >= 0; ) {
            out.write(buffer, 0, n);
            if (out.size() > most) throw new IOException("Too long");
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
