package com.carsoreo.streamcast.link;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** A small web server for the home network: one request per connection, and nobody from outside is answered. */
public final class HttpServer implements Closeable {

    public interface Handler {
        void handle(Request request, Reply reply) throws IOException;
    }

    public static final class Request {
        public String method;
        /** As it was sent, with what follows the question mark. */
        public String target;
        /** Names in any case. */
        public final Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        public byte[] body = new byte[0];

        public String path() {
            return target.split("\\?", 2)[0];
        }

        public String query(String name) {
            String[] parts = target.split("\\?", 2);
            if (parts.length == 2) {
                for (String pair : parts[1].split("&")) if (pair.startsWith(name + "=")) return pair.substring(name.length() + 1);
            }
            return null;
        }
    }

    public static final class Reply {
        private final OutputStream out;
        private boolean started;

        Reply(OutputStream out) {
            this.out = out;
        }

        public void send(int status, String type, byte[] body) throws IOException {
            head(status, Map.of("Content-Type", type, "Content-Length", String.valueOf(body.length)));
            out.write(body);
            out.flush();
        }

        /** @param length -1 when not known: then the body goes in chunks, so that one that breaks off is noticed */
        public void stream(int status, Map<String, String> headers, InputStream body, long length) throws IOException {
            Map<String, String> all = new TreeMap<>(headers);
            all.put(length < 0 ? "Transfer-Encoding" : "Content-Length", length < 0 ? "chunked" : String.valueOf(length));
            head(status, all);
            byte[] buffer = new byte[32_768];
            long left = length < 0 ? Long.MAX_VALUE : length;
            while (left > 0) {
                int n = body.read(buffer, 0, (int) Math.min(buffer.length, left));
                if (n < 0) break;
                if (length < 0) out.write((Integer.toHexString(n) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(buffer, 0, n);
                if (length < 0) out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                left -= n;
            }
            if (length < 0) out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }

        private void head(int status, Map<String, String> headers) throws IOException {
            started = true;
            StringBuilder head = new StringBuilder("HTTP/1.1 " + status + " " + (status < 400 ? "OK" : "Error") + "\r\nConnection: close\r\nCache-Control: no-store\r\n");
            for (Map.Entry<String, String> header : headers.entrySet()) head.append(header.getKey()).append(": ").append(header.getValue()).append("\r\n");
            out.write(head.append("\r\n").toString().getBytes(StandardCharsets.ISO_8859_1));
        }
    }

    private static final int LARGEST_HEAD = 32_768;
    private static final int LARGEST_BODY = 512 * 1024;
    private static final int READ_MS = 10_000;
    /** One device must not take all the workers. */
    private static final int MOST_PER_ADDRESS = 12;

    private final ServerSocket socket;
    private final Handler handler;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(0, 32, 30, TimeUnit.SECONDS, new SynchronousQueue<>());
    private final Map<InetAddress, Integer> open = new ConcurrentHashMap<>();

    /** @param at port 0 for any free one */
    public HttpServer(InetSocketAddress at, Handler handler) throws IOException {
        this.handler = handler;
        socket = new ServerSocket();
        socket.setReuseAddress(true);
        try {
            socket.bind(at);
        } catch (IOException e) {
            socket.close();
            throw e;
        }
        Thread listener = new Thread(this::listen, "http-" + port());
        listener.setDaemon(true);
        listener.start();
    }

    public int port() {
        return socket.getLocalPort();
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException e) {
            // Closed is what it should be.
        }
        workers.shutdownNow();
    }

    private void listen() {
        while (!socket.isClosed()) {
            Socket client;
            try {
                client = socket.accept();
            } catch (IOException e) {
                if (socket.isClosed()) return;
                pause();          // out of file handles, most likely
                continue;
            }
            InetAddress from = client.getInetAddress();
            if (open.merge(from, 1, Integer::sum) > MOST_PER_ADDRESS) {
                left(from);
                close(client);
                continue;
            }
            try {
                workers.execute(() -> {
                    try {
                        serve(client);
                    } finally {
                        left(from);
                    }
                });
            } catch (RejectedExecutionException e) {
                left(from);
                close(client);
            }
        }
    }

    private void left(InetAddress from) {
        open.computeIfPresent(from, (address, n) -> n > 1 ? n - 1 : null);
    }

    private void serve(Socket client) {
        try {
            if (!PrivateAddress.ok(client.getInetAddress())) return;
            client.setSoTimeout(READ_MS);
            client.setTcpNoDelay(true);
            Reply reply = new Reply(new BufferedOutputStream(client.getOutputStream(), 32_768));
            Request request = read(new BufferedInputStream(client.getInputStream()));
            if (request == null) {
                reply.send(400, "text/plain", new byte[0]);
                return;
            }
            try {
                handler.handle(request, reply);
            } catch (RuntimeException e) {
                if (!reply.started) reply.send(500, "text/plain", new byte[0]);
            }
        } catch (IOException | RuntimeException e) {
            // The other side went away, or sent nonsense: on Android, an exception that gets out of here ends the app.
        } finally {
            close(client);
        }
    }

    /** Null when it is no proper request, or when it takes too long: a byte now and then would hold a worker for days. */
    static Request read(InputStream in) throws IOException {
        long until = System.nanoTime() + READ_MS * 1_000_000L;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int inARow = 0;
        while (inARow < 2) {
            int b = in.read();
            if (b < 0 || bytes.size() >= LARGEST_HEAD || System.nanoTime() > until) return null;
            if (b == '\n') inARow++;
            else if (b != '\r') inARow = 0;
            bytes.write(b);
        }
        String[] lines = new String(bytes.toByteArray(), StandardCharsets.ISO_8859_1).split("\r?\n");
        if (lines.length == 0) return null;
        String[] first = lines[0].split(" ");
        if (first.length != 3 || !first[1].startsWith("/")) return null;
        Request request = new Request();
        request.method = first[0].toUpperCase(Locale.ROOT);
        request.target = first[1];
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon < 1) return null;
            request.headers.put(lines[i].substring(0, colon).trim(), lines[i].substring(colon + 1).trim());
        }
        if (request.headers.containsKey("Transfer-Encoding")) return null;
        String length = request.headers.getOrDefault("Content-Length", "0");
        if (!length.matches("\\d{1,7}") || Integer.parseInt(length) > LARGEST_BODY) return null;
        request.body = new byte[Integer.parseInt(length)];
        for (int at = 0; at < request.body.length; ) {
            int n = in.read(request.body, at, request.body.length - at);
            if (n < 0 || System.nanoTime() > until) return null;
            at += n;
        }
        return request;
    }

    private static void close(Socket client) {
        try {
            client.close();
        } catch (IOException e) {
            // Gone already.
        }
    }

    private static void pause() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
