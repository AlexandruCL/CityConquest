package cityconquest.bots;

import java.time.Instant;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The JSON a bot sends: /play frames (contracts/play-draft.md) or a presence.pings.v1 record. */
public final class Frames {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** One position, before it is written in either shape. */
    public record Fix(long deviceSeq, LatLon at, double accuracyM, double speedKmh, long steps, boolean mockFlag,
                      Instant deviceTs) {}

    private Frames() {}

    /** PlayHello: the first frame on /play. */
    public static String hello(String playerId) {
        return JSON.writeValueAsString(JSON.createObjectNode()
                .put("type", "hello").put("playerId", playerId).put("lastDeviceSeq", 0));
    }

    /** PlayPosition: the client sends no cell, the gateway computes it. */
    public static String position(Fix f) {
        ObjectNode n = JSON.createObjectNode().put("type", "position");
        fix(n, f);
        return JSON.writeValueAsString(n);
    }

    /**
     * PlayerPosition on presence.pings.v1, as presence-gateway will write it (design §3.5 sample): the /play fields
     * plus type, playerId, the resolution-9 cell, sessionId and the server receive time, which is authoritative
     * (§3.4). {@code team} and {@code sanctionVersion} are the interim fields the engine uses until W1 emits
     * PlayerJoined.
     */
    public static String ping(String playerId, String team, String sessionId, String h3, Fix f) {
        ObjectNode n = JSON.createObjectNode()
                .put("type", "PlayerPosition")
                .put("playerId", playerId).put("team", team).put("sanctionVersion", 0)
                .put("sessionId", sessionId).put("h3", h3);
        fix(n, f);
        n.put("serverTs", Instant.now().toString());
        return JSON.writeValueAsString(n);
    }

    private static void fix(ObjectNode n, Fix f) {
        n.put("deviceSeq", f.deviceSeq())
                .put("lat", round(f.at().lat(), 6)).put("lon", round(f.at().lon(), 6))
                .put("accuracyM", round(f.accuracyM(), 1)).put("speedKmh", round(f.speedKmh(), 1))
                .put("steps", f.steps()).put("mockFlag", f.mockFlag())
                .put("deviceTs", f.deviceTs().toString());
    }

    private static double round(double v, int places) {
        double scale = Math.pow(10, places);
        return Math.round(v * scale) / scale;
    }

    /** The {@code type} of a server frame, or null. */
    public static String type(String frame) {
        try {
            var t = JSON.readTree(frame).get("type");
            return t != null && t.isString() ? t.stringValue() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
