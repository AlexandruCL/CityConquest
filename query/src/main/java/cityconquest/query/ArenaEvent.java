package cityconquest.query;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import com.uber.h3core.H3Core;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.support.KafkaHeaders;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

record ArenaEvent(String kind, String id, String aggregate, long version, Instant occurred,
                  ObjectNode body, String hex, boolean latest, boolean ranking) {

    private static final Logger LOG = LoggerFactory.getLogger(ArenaEvent.class);
    private static final int MAX_CASE_HEXES = 30;

    static ArenaEvent read(ConsumerRecord<String, String> record, JsonMapper json, H3Core h3) {
        String offset = record.topic() + ":" + record.partition() + ":" + record.offset();
        Instant received = Instant.ofEpochMilli(Math.max(0, record.timestamp()));
        if (record.topic().endsWith(".dlt")) {
            var original = record.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_TOPIC);
            var partition = record.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_PARTITION);
            var position = record.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_OFFSET);
            String topic = original == null ? null : new String(original.value(), StandardCharsets.UTF_8);
            if (topic != null && partition != null && position != null
                    && partition.value().length == 4 && position.value().length == 8) {
                offset = record.topic() + ":" + topic + ":" + ByteBuffer.wrap(partition.value()).getInt()
                        + ":" + ByteBuffer.wrap(position.value()).getLong();
            }
            var body = json.createObjectNode().put("id", offset).put("topic", record.topic())
                    .put("key", record.key()).put("receivedAt", received.toString())
                    .put("payload", record.value() == null ? null : record.value().substring(0, Math.min(8192, record.value().length())));
            if (topic != null) body.put("originalTopic", topic);
            var failure = record.headers().lastHeader(KafkaHeaders.DLT_EXCEPTION_MESSAGE);
            if (failure != null && failure.value() != null) {
                String message = new String(failure.value(), StandardCharsets.UTF_8);
                body.put("error", message.substring(0, Math.min(512, message.length())));
            }
            return new ArenaEvent("dlt", offset, offset, 0, received, body, null, false, false);
        }
        if (record.value() == null && record.topic().equals("hex.owners.v1")) {
            // Ledger never deletes ownership records. A Kafka tombstone has no owner version.
            return null;
        }
        try {
            if (!(json.readTree(record.value()) instanceof ObjectNode body)) throw invalid("Expected a JSON object");
            return switch (record.topic()) {
                case "hex.owners.v1" -> {
                    String cell = cell(body, h3);
                    if (!body.has("ownerTeam")) throw invalid("Missing ownerTeam");
                    if (!body.get("ownerTeam").isNull()) team(body, "ownerTeam");
                    bounded(body, "weight", 0, Double.MAX_VALUE);
                    bool(body, "masked");
                    long version = number(body, "ownerVersion");
                    yield new ArenaEvent("owner", cell + ":" + version, cell, version, received, body, cell, true, false);
                }
                case "hex.progress.v1" -> {
                    String cell = cell(body, h3);
                    if (!body.path("progress").isObject()) throw invalid("Missing progress");
                    for (String team : Set.of("RED", "BLUE", "GREEN")) {
                        bounded(body.path("progress"), team, 0, 100);
                    }
                    bool(body, "contested");
                    long version = body.has("version") ? number(body, "version") : record.offset();
                    if (body.has("ownerVersion")) number(body, "ownerVersion");
                    yield new ArenaEvent("progress", cell + ":" + version, cell, version,
                            time(body, "occurredAt", received), body, cell, true, false);
                }
                case "game.events.v1" -> game(body, h3, received);
                case "fairplay.signals.v1" -> {
                    String id = required(body, "caseId");
                    required(body, "playerId");
                    strings(body, "ruleHits", 100);
                    strings(body, "evidenceIds", 200);
                    bounded(body, "modelScore", 0, 1);
                    Instant at = time(body, "occurredAt", received);
                    if (!body.has("day")) body.put("day", at.atOffset(ZoneOffset.UTC).toLocalDate().toString());
                    else LocalDate.parse(required(body, "day"));
                    if (!body.path("featureSummary").isTextual()) {
                        body.put("featureSummary", body.has("features") ? body.get("features").toString() : "");
                    }
                    if (body.has("hexes")) caseHexes(body, id, h3);
                    long version = body.has("aggregateVersion") ? number(body, "aggregateVersion") : 0;
                    yield new ArenaEvent("case", id + ":" + version, id, version, at, body, null, true, false);
                }
                case "proposal.events.v1" -> {
                    String id = required(body, "proposalId");
                    String status = switch (required(body, "type")) {
                        case "ProposalCreated" -> "PENDING";
                        case "ProposalApproved" -> "APPROVED";
                        case "ProposalRejected" -> "REJECTED";
                        case "ProposalApplied" -> "APPLIED";
                        case "ProposalExpired" -> "EXPIRED";
                        default -> throw invalid("Unknown proposal event");
                    };
                    body.put("status", status);
                    if (!body.has("outcome")) body.putNull("outcome");
                    long version = number(body, "aggregateVersion");
                    yield new ArenaEvent("proposal", id + ":" + version, id, version,
                            time(body, "occurredAt", received), body, null, true, false);
                }
                case "presence.pings.v1" -> {
                    String player = required(body, "playerId");
                    long sequence = number(body, "deviceSeq");
                    String cell = cell(body, h3);
                    Instant at = time(body, "deviceTs", received);
                    var summary = json.createObjectNode().put("h3", cell);
                    for (String field : Set.of("speedKmh", "accuracyM", "distanceM")) {
                        if (body.has(field)) summary.put(field, bounded(body, field, 0, 1_000_000));
                    }
                    if (body.has("jump")) summary.put("jump", bool(body, "jump"));
                    // Keep derived telemetry only. A device session can restart its sequence.
                    String session = body.has("sessionId") ? required(body, "sessionId") : at.toString();
                    yield new ArenaEvent("position", player + ":" + session + ":" + sequence,
                            player, sequence, at, summary, cell, false, false);
                }
                default -> throw invalid("Unsupported topic");
            };
        } catch (JacksonException | DateTimeParseException | NullPointerException e) {
            throw new InvalidEvent("Malformed event", e);
        }
    }

    private static ArenaEvent game(ObjectNode body, H3Core h3, Instant received) {
        String type = required(body, "type");
        String kind = switch (type) {
            case "HexCaptured", "CaptureReverted", "CaptureRejected" -> "capture";
            case "TeamPointsAwarded" -> "points";
            case "PlayerSanctioned" -> "sanction";
            default -> null;
        };
        if (kind == null) return null;
        String id = required(body, "eventId");
        String aggregate = required(body, "aggregateId");
        long version = number(body, "aggregateVersion");
        Instant at = time(body, "ledgerTs", received);
        String hex = kind.equals("capture") ? cell(body, h3) : null;
        if (type.equals("HexCaptured")) {
            team(body, "toTeam");
            strings(body, "contributors", 20_000);
            required(body, "captureId");
        }
        if (type.equals("CaptureReverted")) required(body, "captureId");
        if (kind.equals("points")) {
            team(body, "teamId");
            bounded(body, "points", -1_000_000, 1_000_000);
        }
        if (type.equals("HexCaptured") || type.equals("CaptureReverted") || kind.equals("points") || kind.equals("sanction")) {
            id = type + ":" + aggregate + ":" + version;
        }
        return new ArenaEvent(kind, id, aggregate, version, at, body, hex, false,
                kind.equals("points") || kind.equals("capture") && !type.equals("CaptureRejected"));
    }

    static String cell(JsonNode body, H3Core h3) {
        String value = required(body, "h3");
        if (!value.matches("[0-9a-f]{15}") || !h3.isValidCell(value) || h3.getResolution(value) != 9)
            throw invalid("Invalid resolution-9 h3");
        return value;
    }

    private static void team(JsonNode body, String field) {
        if (!Set.of("RED", "BLUE", "GREEN").contains(required(body, field))) throw invalid("Invalid team");
    }

    private static String required(JsonNode body, String name) {
        var value = body.path(name);
        if (!value.isTextual() || value.asText().isBlank() || value.asText().length() > 180) throw invalid("Invalid " + name);
        return value.asText();
    }

    /** Optional res-9 cells of a case (W5 draft, W2 emits): bad or extra cells are dropped, the case is kept. */
    private static void caseHexes(ObjectNode body, String caseId, H3Core h3) {
        JsonNode given = body.path("hexes");
        ArrayNode kept = body.arrayNode();
        for (JsonNode item : given) {
            String cell = item.isTextual() ? item.asText() : "";
            if (kept.size() < MAX_CASE_HEXES && cell.matches("[0-9a-f]{15}") && h3.isValidCell(cell) && h3.getResolution(cell) == 9) kept.add(cell);
        }
        if (kept.size() != given.size()) LOG.warn("Case {}: kept {} of {} hexes (res-9 cells only, at most {})", caseId, kept.size(), given.size(), MAX_CASE_HEXES);
        if (kept.isEmpty()) body.remove("hexes");
        else body.set("hexes", kept);
    }

    private static void strings(JsonNode body, String name, int limit) {
        var value = body.path(name);
        if (!value.isArray() || value.size() > limit) throw invalid("Invalid " + name);
        for (JsonNode item : value) {
            if (!item.isTextual() || item.asText().isBlank() || item.asText().length() > 180)
                throw invalid("Invalid " + name);
        }
    }

    private static boolean bool(JsonNode body, String name) {
        if (!body.path(name).isBoolean()) throw invalid("Invalid " + name);
        return body.path(name).asBoolean();
    }

    private static long number(JsonNode body, String name) {
        var value = body.path(name);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() < 0) throw invalid("Invalid " + name);
        return value.asLong();
    }

    private static double bounded(JsonNode body, String name, double min, double max) {
        var value = body.path(name);
        double number = value.asDouble();
        if (!value.isNumber() || !Double.isFinite(number) || number < min || number > max) throw invalid("Invalid " + name);
        return number;
    }

    private static Instant time(JsonNode body, String name, Instant fallback) {
        return body.has(name) ? Instant.parse(required(body, name)) : fallback;
    }

    private static InvalidEvent invalid(String message) { return new InvalidEvent(message, null); }

    static final class InvalidEvent extends RuntimeException {
        InvalidEvent(String message, Throwable cause) { super(message, cause); }
    }
}
