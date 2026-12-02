package cityconquest.gateway;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which sockets want which hexes (design §3.7: "subscriptions per surrounding hex"). A socket follows its player's
 * cell after hysteresis and the ring around it, so the map and the capture ring stay current.
 */
final class Subscriptions<C> {
    private final ConcurrentHashMap<String, Set<C>> byHex = new ConcurrentHashMap<>();
    private final Geo geo;
    private final int ring;

    Subscriptions(Geo geo, int ring) {
        this.geo = geo;
        this.ring = ring;
    }

    /** The hexes a player in {@code cell} follows. */
    List<String> around(String cell) {
        return geo.disk(cell, ring);
    }

    /** Moves a socket from the hexes around {@code from} (null: none) to those around {@code to}. */
    void move(C c, String from, String to) {
        Set<String> old = from == null ? Set.of() : new HashSet<>(around(from));
        Set<String> now = new HashSet<>(around(to));
        for (String h : old) {
            if (!now.contains(h)) remove(c, h);
        }
        for (String h : now) {
            if (!old.contains(h)) byHex.computeIfAbsent(h, k -> ConcurrentHashMap.newKeySet()).add(c);
        }
    }

    void leave(C c, String cell) {
        if (cell == null) return;
        for (String h : around(cell)) remove(c, h);
    }

    Set<C> of(String h3) {
        return byHex.getOrDefault(h3, Set.of());
    }

    int hexes() {
        return byHex.size();
    }

    private void remove(C c, String h3) {
        byHex.computeIfPresent(h3, (k, set) -> {
            set.remove(c);
            return set.isEmpty() ? null : set;
        });
    }
}
