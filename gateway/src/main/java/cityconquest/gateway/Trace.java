package cityconquest.gateway;

import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

/**
 * W3C trace context (design §3.13: logs carry {@code traceparent} from the WebSocket frame on). The gateway puts a
 * {@code traceparent} header on each ping; fairplay-detector gives the SuspicionRaised it causes the same trace.
 */
final class Trace {
    static final String HEADER = "traceparent";
    private static final Pattern VALID = Pattern.compile("00-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}");

    private Trace() {}

    /** A child of {@code parent}, or a new trace when there is none or it is not valid. */
    static String child(String parent) {
        var m = parent == null ? null : VALID.matcher(parent);
        String traceId = m != null && m.matches() && !m.group(1).equals("0".repeat(32)) ? m.group(1) : hex(16);
        return "00-" + traceId + "-" + hex(8) + "-01";
    }

    private static String hex(int bytes) {
        var r = ThreadLocalRandom.current();
        StringBuilder sb = new StringBuilder(bytes * 2);
        for (int i = 0; i < bytes; i++) sb.append(String.format("%02x", r.nextInt(256)));
        return sb.toString();
    }
}
