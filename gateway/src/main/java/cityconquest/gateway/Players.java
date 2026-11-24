package cityconquest.gateway;

import java.util.concurrent.ConcurrentHashMap;

/** Every player the gateway has seen since it started. Week 1 keeps them all; idle eviction comes with Week 3. */
public final class Players {
    private final ConcurrentHashMap<String, PlayerState> players = new ConcurrentHashMap<>();
    private final Hysteresis.Settings hysteresis;
    private final Geo geo;

    public Players(Hysteresis.Settings hysteresis, Geo geo) {
        this.hysteresis = hysteresis;
        this.geo = geo;
    }

    public PlayerState of(String playerId) {
        return players.computeIfAbsent(playerId, id -> new PlayerState(new Hysteresis(hysteresis, geo), geo));
    }
}
