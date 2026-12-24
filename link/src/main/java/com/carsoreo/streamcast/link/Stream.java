package com.carsoreo.streamcast.link;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;

/** A link with everything that has to be sent along. */
public final class Stream {

    public final String id;
    public final String url;
    public final Media.Kind kind;
    public final String title;
    /** Sent with every request for the stream. */
    public final Map<String, String> headers;
    /** By scheme and host, such as "https://a.example": sent there and nowhere else. */
    public final Map<String, Map<String, String>> hosts;

    public Stream(String id, String url, Media.Kind kind, String title, Map<String, String> headers, Map<String, Map<String, String>> hosts) {
        this.id = id;
        this.url = url;
        this.kind = kind;
        this.title = title == null ? "" : title;
        this.headers = headers;
        this.hosts = hosts;
    }

    /** A port makes no difference to a cookie. */
    static String hostKey(String url) {
        return Urls.origin(url).replaceFirst(":\\d+$", "");
    }

    public Map<String, String> headersFor(String url) {
        Map<String, String> all = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        all.putAll(headers);
        all.putAll(hosts.getOrDefault(hostKey(url), Map.of()));
        return all;
    }

    public JSONObject toJson() {
        JSONObject byHost = new JSONObject();
        for (Map.Entry<String, Map<String, String>> host : hosts.entrySet()) byHost.put(host.getKey(), new JSONObject(host.getValue()));
        return new JSONObject().put("id", id).put("url", url).put("kind", kind.name()).put("title", title)
                .put("headers", new JSONObject(headers)).put("hosts", byHost);
    }

    /** @throws JSONException when anything in it is not as {@link #toJson} makes it */
    public static Stream parse(JSONObject json) throws JSONException {
        String url = json.getString("url");
        if (!Urls.isWeb(url) || url.length() > 16_384) throw new JSONException("no web address");
        Media.Kind kind;
        try {
            kind = Media.Kind.valueOf(json.getString("kind"));
        } catch (IllegalArgumentException e) {
            throw new JSONException("unknown kind");
        }
        if (!kind.plays()) throw new JSONException("nothing to play");
        String id = json.getString("id");
        if (!id.matches("[A-Za-z0-9_-]{1,64}")) throw new JSONException("bad id");
        String title = json.optString("title");
        Map<String, Map<String, String>> hosts = new TreeMap<>();
        JSONObject byHost = json.optJSONObject("hosts");
        if (byHost != null) {
            for (Iterator<String> keys = byHost.keys(); keys.hasNext(); ) {
                String host = keys.next();
                hosts.put(host, headers(byHost.getJSONObject(host)));
            }
        }
        return new Stream(id, url, kind, title.length() > 200 ? title.substring(0, 200) : title, headers(json.optJSONObject("headers")), hosts);
    }

    private static Map<String, String> headers(JSONObject json) throws JSONException {
        Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (json == null) return headers;
        for (Iterator<String> keys = json.keys(); keys.hasNext(); ) {
            String name = keys.next();
            String value = json.getString(name);
            if (!HeaderChoice.isName(name) || !HeaderChoice.isValue(value)) throw new JSONException("bad header");
            headers.put(name, value);
        }
        return headers;
    }

    /** Without the link and the headers, so that it can be logged. */
    @Override
    public String toString() {
        return kind + " from " + Urls.forLog(url);
    }
}
