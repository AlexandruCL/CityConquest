package cityconquest.gateway;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The /play frames (contracts/play-draft.md, schemas/Play*.schema.json) and the presence.pings.v1 record
 * (schemas/PlayerPosition.schema.json). Reading checks what the schemas require; extra fields are allowed.
 */
public final class PlayFrames {
    /** A frame the gateway refuses; the message is the dead-letter reason. */
    public static final class Malformed extends RuntimeException {
        Malformed(String reason) {
            super(reason, null, false, false);
        }
    }

    public record Hello(String playerId, long lastDeviceSeq) {}

    public record Position(long deviceSeq, double lat, double lon, double accuracyM, double speedKmh, long steps,
                           boolean mockFlag, Instant deviceTs) {}

    /** What the gateway adds to a position before it goes on presence.pings.v1. */
    public record Ping(String playerId, String sessionId, String h3, String rawH3, Double distanceM, String team,
                       Long sanctionVersion, Instant serverTs, Position position) {}

    private static final String[] TEAMS = {"RED", "BLUE", "GREEN"};
    // the ledger's player ids are free text; this keeps keys and logs sane
    private static final Pattern PLAYER_ID = Pattern.compile("[A-Za-z0-9_.:-]{1,64}");

    private final JsonMapper json = JsonMapper.builder().build();

    /** A JSON object with a string {@code type}. */
    public ObjectNode parse(String text) {
        JsonNode n;
        try {
            n = json.readTree(text);
        } catch (JacksonException e) {
            throw new Malformed("not JSON");
        }
        if (!(n instanceof ObjectNode o)) throw new Malformed("not a JSON object");
        if (!o.path("type").isString()) throw new Malformed("missing type");
        return o;
    }

    public static String type(ObjectNode frame) {
        return frame.get("type").stringValue();
    }

    public Hello hello(ObjectNode n) {
        JsonNode id = n.get("playerId");
        if (id == null || !id.isString() || !PLAYER_ID.matcher(id.stringValue()).matches()) {
            throw new Malformed("hello: playerId must be 1 to 64 of [A-Za-z0-9_.:-]");
        }
        return new Hello(id.stringValue(), count(n, "lastDeviceSeq", "hello"));
    }

    public Position position(ObjectNode n) {
        double lat = number(n, "lat"), lon = number(n, "lon");
        if (lat < -90 || lat > 90) throw new Malformed("position: lat out of range");
        if (lon < -180 || lon > 180) throw new Malformed("position: lon out of range");
        double accuracy = number(n, "accuracyM"), speed = number(n, "speedKmh");
        if (accuracy < 0) throw new Malformed("position: accuracyM below 0");
        if (speed < 0) throw new Malformed("position: speedKmh below 0");
        JsonNode mock = n.get("mockFlag");
        if (mock == null || !mock.isBoolean()) throw new Malformed("position: mockFlag must be a boolean");
        return new Position(count(n, "deviceSeq", "position"), lat, lon, accuracy, speed, count(n, "steps", "position"),
                mock.booleanValue(), time(n, "deviceTs"));
    }

    /** PlayWelcome, plus the resume point: the last deviceSeq the gateway took from this player, and the session. */
    public String welcome(String playerId, long lastDeviceSeq, String sessionId) {
        return json.writeValueAsString(json.createObjectNode().put("type", "welcome").put("playerId", playerId)
                .put("lastDeviceSeq", lastDeviceSeq).put("sessionId", sessionId));
    }

    /**
     * The Week 1 stub (plan section 2): a fake PlayHexProgress for the player's cell, no owner and no progress, the
     * player present. Week 2 replaces it with the fan-out from hex.progress.v1.
     */
    public String stubHexProgress(String h3, String team) {
        ObjectNode n = json.createObjectNode().put("type", "hexProgress").put("h3", h3).putNull("owner")
                .put("contested", false).put("stub", true);
        ObjectNode progress = n.putObject("progress"), presence = n.putObject("presence");
        for (String t : TEAMS) {
            progress.put(t, 0);
            presence.put(t, t.equals(team) ? 1 : 0);
        }
        return json.writeValueAsString(n);
    }

    /**
     * PlayHexProgress from a hex.progress.v1 record (schemas/HexProgress.schema.json maps 1:1): the frame the phone's
     * capture ring and map read. {@code ownerVersion} and {@code version} are passed on.
     */
    public String hexProgress(JsonNode r, Geo geo) {
        String h3 = r.path("h3").isString() ? r.get("h3").stringValue() : null;
        if (!geo.isCell(h3)) throw new Malformed("hex.progress.v1: h3 must be a resolution-9 cell");
        JsonNode owner = r.get("owner");
        if (owner != null && !owner.isNull() && !isTeam(owner)) throw new Malformed("hex.progress.v1: unknown owner");
        if (!r.path("contested").isBoolean()) throw new Malformed("hex.progress.v1: contested must be a boolean");
        ObjectNode n = json.createObjectNode().put("type", "hexProgress").put("h3", h3);
        if (owner == null || owner.isNull()) n.putNull("owner");
        else n.put("owner", owner.stringValue());
        n.put("contested", r.get("contested").booleanValue());
        ObjectNode progress = n.putObject("progress"), presence = n.putObject("presence");
        for (String t : TEAMS) {
            JsonNode p = r.path("progress").get(t);
            if (p == null || !p.isIntegralNumber() || p.intValue() < 0 || p.intValue() > 100) {
                throw new Malformed("hex.progress.v1: progress." + t + " must be an integer from 0 to 100");
            }
            progress.put(t, p.intValue());
            JsonNode c = r.path("presence").get(t);
            presence.put(t, c != null && c.isIntegralNumber() ? Math.max(0, c.intValue()) : 0);
        }
        if (r.path("ownerVersion").isIntegralNumber()) n.put("ownerVersion", r.get("ownerVersion").longValue());
        if (r.path("version").isIntegralNumber()) n.put("version", r.get("version").longValue());
        return json.writeValueAsString(n);
    }

    /** {@code hexCaptured} from HexCaptured on game.events.v1: the hex colour changes now (design §3.4). */
    public String hexCaptured(JsonNode e) {
        JsonNode to = e.get("toTeam");
        if (to == null || !isTeam(to)) throw new Malformed("HexCaptured: toTeam must be a team");
        ObjectNode n = json.createObjectNode().put("type", "hexCaptured").put("h3", e.path("h3").asString(""))
                .put("owner", to.stringValue());
        JsonNode from = e.get("fromTeam");
        if (from != null && isTeam(from)) n.put("fromTeam", from.stringValue());
        else n.putNull("fromTeam");
        if (e.path("ownerVersion").isIntegralNumber()) n.put("ownerVersion", e.get("ownerVersion").longValue());
        return json.writeValueAsString(n);
    }

    /** {@code alert} to a sanctioned player (design §3.4: "the gateway warns the player"). */
    public String sanctionAlert(JsonNode e) {
        ObjectNode n = json.createObjectNode().put("type", "alert").put("kind", "SANCTIONED")
                .put("level", e.path("level").asString("WARN"))
                .put("sanctionVersion", e.path("sanctionVersion").asLong(0));
        JsonNode ends = e.get("endsAt");
        if (ends != null && ends.isString()) n.put("endsAt", ends.stringValue());
        else n.putNull("endsAt");
        return json.writeValueAsString(n);
    }

    /** {@code alert} CAPTURE_REVERTED from CaptureReverted: h3, the owner the ledger kept or restored, ownerVersion. */
    public String captureRevertedAlert(JsonNode e, Geo geo) {
        String h3 = e.path("h3").asString("");
        if (!geo.isCell(h3)) throw new Malformed("CaptureReverted: h3 must be a resolution-9 cell");
        JsonNode owner = e.get("ownerTeam");
        if (owner != null && !owner.isNull() && !isTeam(owner)) throw new Malformed("CaptureReverted: ownerTeam must be a team or null");
        if (!e.path("ownerVersion").isIntegralNumber()) throw new Malformed("CaptureReverted: ownerVersion must be an integer");
        ObjectNode n = json.createObjectNode().put("type", "alert").put("kind", "CAPTURE_REVERTED").put("h3", h3);
        if (owner == null || owner.isNull()) n.putNull("owner");
        else n.put("owner", owner.stringValue());
        n.put("ownerVersion", e.get("ownerVersion").longValue());
        return json.writeValueAsString(n);
    }

    public JsonNode read(String text) {
        try {
            return json.readTree(text);
        } catch (JacksonException e) {
            throw new Malformed("not JSON");
        }
    }

    private static boolean isTeam(JsonNode n) {
        if (!n.isString()) return false;
        for (String t : TEAMS) if (t.equals(n.stringValue())) return true;
        return false;
    }

    /** PlayerPosition on presence.pings.v1, key = playerId. */
    public String ping(Ping p) {
        Position f = p.position();
        ObjectNode n = json.createObjectNode()
                .put("type", "PlayerPosition")
                .put("playerId", p.playerId())
                .put("deviceSeq", f.deviceSeq())
                .put("h3", p.h3())
                .put("lat", f.lat()).put("lon", f.lon())
                .put("accuracyM", f.accuracyM()).put("speedKmh", f.speedKmh())
                .put("steps", f.steps()).put("mockFlag", f.mockFlag())
                .put("deviceTs", f.deviceTs().toString())
                .put("serverTs", p.serverTs().toString())
                .put("sessionId", p.sessionId())
                .put("rawH3", p.rawH3());
        if (p.distanceM() != null) n.put("distanceM", Math.round(p.distanceM() * 10) / 10.0);
        if (p.team() != null) n.put("team", p.team());
        if (p.sanctionVersion() != null) n.put("sanctionVersion", p.sanctionVersion());
        return json.writeValueAsString(n);
    }

    private static double number(ObjectNode n, String field) {
        JsonNode v = n.get(field);
        if (v == null || !v.isNumber() || !Double.isFinite(v.doubleValue())) {
            throw new Malformed("position: " + field + " must be a number");
        }
        return v.doubleValue();
    }

    private static long count(ObjectNode n, String field, String frame) {
        JsonNode v = n.get(field);
        if (v == null || !v.isIntegralNumber() || !v.canConvertToLong() || v.longValue() < 0) {
            throw new Malformed(frame + ": " + field + " must be an integer of at least 0");
        }
        return v.longValue();
    }

    private static Instant time(ObjectNode n, String field) {
        JsonNode v = n.get(field);
        if (v == null || !v.isString() || !v.stringValue().endsWith("Z")) {
            throw new Malformed("position: " + field + " must be a date-time ending in Z");
        }
        try {
            return Instant.parse(v.stringValue());
        } catch (DateTimeParseException e) {
            throw new Malformed("position: " + field + " must be a date-time ending in Z");
        }
    }
}
