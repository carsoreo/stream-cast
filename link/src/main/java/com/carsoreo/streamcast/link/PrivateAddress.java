package com.carsoreo.streamcast.link;

import java.io.UnsupportedEncodingException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URLDecoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The home network, and nothing outside it. */
public final class PrivateAddress {

    private static final Pattern IPV4 = Pattern.compile("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})");
    private static final Pattern HOST_PORT = Pattern.compile("(\\d+\\.\\d+\\.\\d+\\.\\d+|\\[[0-9A-Fa-f:.]+(?:%\\w+)?])(?::(\\d{1,5}))?");

    private PrivateAddress() {
    }

    public static boolean ok(InetAddress address) {
        if (address == null || address.isAnyLocalAddress() || address.isMulticastAddress()) return false;
        if (address.isLoopbackAddress() || address.isLinkLocalAddress()) return true;
        // For IPv6, "site local" is the old fec0::/10; what is in use is fc00::/7.
        if (address instanceof Inet6Address) return (address.getAddress()[0] & 0xfe) == 0xfc;
        return address.isSiteLocalAddress();
    }

    /** Whether a web address leads to something at home, as far as one can tell without asking a name server. */
    public static boolean isHome(String url) {
        String host = asRead(Urls.host(url));
        if (host.isEmpty()) return false;
        InetAddress number = literal(host);
        if (number != null) return number.isAnyLocalAddress() || ok(number);
        // A browser reads "192.168.257" and "0xc0.168.1.1" as numbers too.
        return host.indexOf('.') < 0 || host.matches(".*\\.(local|lan|home|internal|localhost|home\\.arpa|fritz\\.box|\\d+|0x[0-9a-f]*)\\.?");
    }

    /** A browser takes other signs for the same letters and dots, and reads what stands behind percent signs. */
    private static String asRead(String host) {
        String plain = host;
        try {
            if (host.indexOf('%') >= 0 && !host.startsWith("[")) plain = URLDecoder.decode(host.replace("+", "%2B"), StandardCharsets.UTF_8.name());
        } catch (IllegalArgumentException | UnsupportedEncodingException e) {
            // Then no browser can read it.
        }
        return Normalizer.normalize(plain, Normalizer.Form.NFKC).replace('\u3002', '.').replaceAll("[\\p{Cf}\\u034f\\u180b-\\u180d\\ufe00-\\ufe0f]", "").toLowerCase(Locale.ROOT);
    }

    /** "192.168.0.20", with or without a port, http:// and a slash: made "192.168.0.20:47810". Null when it is not on a home network. */
    public static String clean(String typed, int usualPort) {
        if (typed == null) return null;
        String text = typed.trim().replaceFirst("(?i)^http://", "").replaceFirst("/+$", "");
        Matcher m = HOST_PORT.matcher(text);
        if (!m.matches()) return null;
        int port = m.group(2) == null ? usualPort : Integer.parseInt(m.group(2));
        return port > 0 && port < 65_536 && ok(literal(m.group(1))) ? m.group(1) + ":" + port : null;
    }

    /** A page that lets its own name point to the TV would send that name as the host. */
    static boolean isHostHeader(String host) {
        return clean(host, 80) != null;
    }

    /** Never asks a name server. Null when it is a name and not a number. */
    static InetAddress literal(String text) {
        try {
            if (text.startsWith("[")) return InetAddress.getByName(text);
            Matcher m = IPV4.matcher(text);
            if (!m.matches()) return null;
            for (int i = 1; i <= 4; i++) if (Integer.parseInt(m.group(i)) > 255) return null;
            return InetAddress.getByName(text);
        } catch (UnknownHostException e) {
            return null;
        }
    }
}
