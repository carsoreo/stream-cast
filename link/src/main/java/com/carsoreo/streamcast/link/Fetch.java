package com.carsoreo.streamcast.link;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;

/** One GET, with the headers chosen anew for every host it is redirected to. */
public final class Fetch {

    public interface Headers {
        Map<String, String> forUrl(String url);

        void received(String url, Map<String, List<String>> headers);
    }

    /** What the phone sent with a stream, plus the cookies that came since. */
    public static Headers with(Stream stream) {
        Cookies cookies = new Cookies();
        return new Headers() {
            @Override
            public Map<String, String> forUrl(String url) {
                Map<String, String> headers = stream.headersFor(url);
                String cookie = cookies.header(url, headers.get("Cookie"));
                if (cookie != null) headers.put("Cookie", cookie);
                return headers;
            }

            @Override
            public void received(String url, Map<String, List<String>> headers) {
                cookies.received(url, headers);
            }
        };
    }

    public static final class Answer implements Closeable {
        public final int status;
        /** Where it came from in the end. */
        public final String url;
        public final Map<String, List<String>> headers;
        public final InputStream body;
        /** Of the body as it is read here, -1 when not known. */
        public final long length;
        private final HttpURLConnection connection;

        Answer(int status, String url, HttpURLConnection connection) throws IOException {
            this.status = status;
            this.url = url;
            this.connection = connection;
            headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (Map.Entry<String, List<String>> header : connection.getHeaderFields().entrySet()) {
                if (header.getKey() != null) headers.put(header.getKey(), header.getValue());          // without a name: the status line
            }
            InputStream in = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            if (in == null) in = new ByteArrayInputStream(new byte[0]);
            boolean packed = "gzip".equalsIgnoreCase(connection.getContentEncoding());
            body = packed ? new GZIPInputStream(in) : in;
            length = packed ? -1 : connection.getContentLengthLong();
        }

        public String header(String name) {
            return connection.getHeaderField(name);
        }

        @Override
        public void close() {
            connection.disconnect();
        }
    }

    private static final int MOST_REDIRECTS = 10;
    private static final int CONNECT_MS = 8_000;
    private static final int READ_MS = 12_000;

    private Fetch() {
    }

    /** @param range the value of a Range header, or null */
    public static Answer get(String url, Headers headers, String range) throws IOException {
        for (int i = 0; i <= MOST_REDIRECTS; i++) {
            HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(CONNECT_MS);
            connection.setReadTimeout(READ_MS);
            for (Map.Entry<String, String> header : headers.forUrl(url).entrySet()) connection.setRequestProperty(header.getKey(), header.getValue());
            connection.setRequestProperty("Accept", "*/*");
            connection.setRequestProperty("Accept-Encoding", "identity");
            if (range != null) connection.setRequestProperty("Range", range);
            boolean done = false;
            try {
                int status = connection.getResponseCode();
                headers.received(url, connection.getHeaderFields());
                String to = connection.getHeaderField("Location");
                boolean redirect = status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
                if (!redirect || to == null) {
                    Answer answer = new Answer(status, url, connection);
                    done = true;
                    return answer;
                }
                url = Urls.resolve(url, to);
                if (!Urls.isWeb(url)) throw new IOException("Redirected to something that is no web address");
            } finally {
                if (!done) connection.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }
}
