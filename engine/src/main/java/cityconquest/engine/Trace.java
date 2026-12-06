package cityconquest.engine;

import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

/**
 * W3C trace context (design §3.15: "structured JSON with traceparent from the WebSocket frame through the engine and
 * ledger"). presence-gateway puts a {@code traceparent} header on every ping; the engine gives the CaptureCompleted a
 * hex sends a child of the newest ping of the capturing team, and the ledger continues that trace.
 */
public final class Trace {
    /** The Kafka header and the log field. */
    public static final String HEADER = "traceparent";

    private static final Pattern VALID = Pattern.compile("00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})");
    private static final String ZERO_TRACE = "0".repeat(32);
    private static final String ZERO_SPAN = "0".repeat(16);

    private Trace() {}

    /** True for a version-00 traceparent with a trace ID and a span ID that are not all zeros. */
    public static boolean valid(String traceparent) {
        if (traceparent == null) return false;
        var m = VALID.matcher(traceparent);
        return m.matches() && !m.group(1).equals(ZERO_TRACE) && !m.group(2).equals(ZERO_SPAN);
    }

    /** A new span in {@code parent}'s trace, keeping its flags; a new sampled trace when the parent is missing or invalid. */
    public static String child(String parent) {
        if (!valid(parent)) return "00-" + hex(16) + "-" + hex(8) + "-01";
        var m = VALID.matcher(parent);
        m.matches();
        return "00-" + m.group(1) + "-" + hex(8) + "-" + m.group(3);
    }

    /** The trace ID of a valid traceparent, else null. */
    public static String traceId(String traceparent) {
        return valid(traceparent) ? traceparent.substring(3, 35) : null;
    }

    private static String hex(int bytes) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        StringBuilder sb = new StringBuilder(bytes * 2);
        for (int i = 0; i < bytes; i++) {
            int b = r.nextInt(256);
            sb.append(Character.forDigit(b >> 4, 16)).append(Character.forDigit(b & 15, 16));
        }
        String s = sb.toString();
        return s.chars().allMatch(c -> c == '0') ? hex(bytes) : s;
    }
}
