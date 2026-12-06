package cityconquest.fairplay;

import java.time.Instant;
import java.time.format.DateTimeParseException;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The fields of a PlayerPosition on presence.pings.v1 (contracts/schemas/PlayerPosition.schema.json) the detector reads.
 * {@code serverTs} is the time it trusts (design §3.4); {@code steps} is the pedometer count since the previous position.
 */
public record Position(String playerId, long deviceSeq, double lat, double lon, double accuracyM, double speedKmh,
                       long steps, boolean mockFlag, long atMs, String h3) {

    /** A position without its cell; the case then gets no hex from it. */
    public Position(String playerId, long deviceSeq, double lat, double lon, double accuracyM, double speedKmh,
                    long steps, boolean mockFlag, long atMs) {
        this(playerId, deviceSeq, lat, lon, accuracyM, speedKmh, steps, mockFlag, atMs, null);
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** A record the detector cannot read: it goes to the dead-letter topic. */
    public static final class Malformed extends Exception {
        public Malformed(String message) {
            super(message);
        }
    }

    public static Position parse(String key, String value) throws Malformed {
        if (value == null) throw new Malformed("empty record");
        JsonNode n;
        try {
            n = JSON.readTree(value);
        } catch (JacksonException e) {
            throw new Malformed("not JSON");
        }
        if (!"PlayerPosition".equals(n.path("type").asString(null))) throw new Malformed("type must be PlayerPosition");
        String player = text(n, "playerId");
        if (key != null && !key.equals(player)) throw new Malformed("key is not the playerId");
        double lat = number(n, "lat"), lon = number(n, "lon");
        if (lat < -90 || lat > 90 || lon < -180 || lon > 180) throw new Malformed("lat/lon out of range");
        double accuracy = number(n, "accuracyM"), speed = number(n, "speedKmh");
        if (accuracy < 0 || speed < 0) throw new Malformed("accuracyM and speedKmh must be >= 0");
        JsonNode seq = n.path("deviceSeq"), steps = n.path("steps"), mock = n.path("mockFlag");
        if (!seq.canConvertToLong() || !seq.isIntegralNumber() || seq.asLong() < 0) throw new Malformed("deviceSeq must be an integer >= 0");
        if (!steps.isIntegralNumber() || steps.asLong() < 0) throw new Malformed("steps must be an integer >= 0");
        if (!mock.isBoolean()) throw new Malformed("mockFlag must be a boolean");
        long at;
        try {
            at = Instant.parse(text(n, "serverTs")).toEpochMilli();
        } catch (DateTimeParseException e) {
            throw new Malformed("serverTs is not a timestamp");
        }
        // h3 is the position's res-9 cell; one that is missing or malformed only leaves the case without that hex
        String h3 = n.path("h3").isString() && n.path("h3").stringValue().matches("[0-9a-f]{15}") ? n.path("h3").stringValue() : null;
        return new Position(player, seq.asLong(), lat, lon, accuracy, speed, steps.asLong(), mock.booleanValue(), at, h3);
    }

    /** The serverTs of a record, or -1 when it has none: the topology's timestamp extractor. */
    static long serverTs(String value) {
        try {
            return Instant.parse(JSON.readTree(value).path("serverTs").asString()).toEpochMilli();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** The evidence ID W4 projects and the agent cites. */
    public String evidenceId() {
        return "pos_" + playerId + "_" + deviceSeq;
    }

    private static String text(JsonNode n, String field) throws Malformed {
        JsonNode v = n.get(field);
        if (v == null || !v.isString() || v.stringValue().isEmpty()) throw new Malformed(field + " is required");
        return v.stringValue();
    }

    private static double number(JsonNode n, String field) throws Malformed {
        JsonNode v = n.get(field);
        if (v == null || !v.isNumber()) throw new Malformed(field + " must be a number");
        double d = v.doubleValue();
        if (!Double.isFinite(d)) throw new Malformed(field + " must be finite");
        return d;
    }
}
