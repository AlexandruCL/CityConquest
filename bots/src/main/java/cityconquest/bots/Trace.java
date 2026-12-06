package cityconquest.bots;

import java.util.concurrent.ThreadLocalRandom;

/**
 * W3C trace context, as presence-gateway makes it (design §3.15: logs carry {@code traceparent} from the WebSocket
 * frame on): one trace per connection, a new span for each position.
 */
final class Trace {
    static final String HEADER = "traceparent";

    private Trace() {}

    /** A new sampled trace. */
    static String start() {
        return "00-" + hex(16) + "-" + hex(8) + "-01";
    }

    /** A new span in the trace of {@code parent} (a traceparent made by {@link #start()}). */
    static String child(String parent) {
        return parent.substring(0, 36) + hex(8) + "-01";
    }

    private static String hex(int bytes) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        StringBuilder sb = new StringBuilder(bytes * 2);
        for (int i = 0; i < bytes; i++) {
            int b = i == 0 ? 1 + r.nextInt(255) : r.nextInt(256); // never all zeros
            sb.append(Character.forDigit(b >> 4, 16)).append(Character.forDigit(b & 15, 16));
        }
        return sb.toString();
    }
}
