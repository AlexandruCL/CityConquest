package cityconquest.gateway;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Frames waiting for one socket, conflated by key (design §3.2, H8): a newer frame for the same hex replaces the
 * waiting one, so a slow phone gets the latest state, not a backlog. The size is bounded by the number of keys a
 * connection can receive (its surrounding hexes and a few alerts). Thread-safe: the fan-out threads offer, the
 * socket's event loop polls.
 */
final class WriteQueue {
    private final LinkedHashMap<String, String> pending = new LinkedHashMap<>();

    /** Queues a frame; returns true when it replaced a waiting frame with the same key. */
    synchronized boolean offer(String key, String frame) {
        return pending.put(key, frame) != null;
    }

    /** The oldest waiting frame, or null. */
    synchronized String poll() {
        Iterator<Map.Entry<String, String>> it = pending.entrySet().iterator();
        if (!it.hasNext()) return null;
        String frame = it.next().getValue();
        it.remove();
        return frame;
    }

    synchronized int size() {
        return pending.size();
    }

    synchronized void clear() {
        pending.clear();
    }
}
