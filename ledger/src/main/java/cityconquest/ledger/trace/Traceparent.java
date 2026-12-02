package cityconquest.ledger.trace;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.regex.Pattern;

import org.slf4j.MDC;

/** The W3C traceparent value in the MDC. It is forwarded unchanged: the ledger never makes a new span ID. */
public final class Traceparent {
    public static final String KEY = "traceparent";
    private static final Pattern FORMAT = Pattern.compile("^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$");
    private static final SecureRandom RANDOM = new SecureRandom();

    private Traceparent() {}

    /** The value as given when it is well formed, else a fresh 00-trace-span-01. */
    static String normalize(String value) {
        return value != null && FORMAT.matcher(value).matches() ? value : generate();
    }

    public static String generate() {
        var hex = HexFormat.of();
        byte[] trace = new byte[16];
        byte[] span = new byte[8];
        RANDOM.nextBytes(trace);
        RANDOM.nextBytes(span);
        return "00-" + hex.formatHex(trace) + "-" + hex.formatHex(span) + "-01";
    }

    /** Puts the (normalized) value in the MDC and returns it. */
    public static String set(String value) {
        String v = normalize(value);
        MDC.put(KEY, v);
        return v;
    }

    /** The MDC value, or null when none is set. */
    public static String current() {
        return MDC.get(KEY);
    }

    public static void clear() {
        MDC.remove(KEY);
    }
}
