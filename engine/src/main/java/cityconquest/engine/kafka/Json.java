package cityconquest.engine.kafka;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Optional;

import cityconquest.engine.H3Cells;
import cityconquest.engine.Team;
import cityconquest.engine.hex.Capture;
import cityconquest.engine.hex.Contributor;
import cityconquest.engine.hex.HexActor;
import cityconquest.engine.hex.HexManager;
import cityconquest.engine.hex.HexOutbound;
import cityconquest.engine.hex.HexSnapshot;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** JSON in and out of the engine. The field names follow contracts/schemas. */
public final class Json {
    /** A record the engine cannot use. It goes to the dead-letter topic with this message. */
    public static final class InvalidRecord extends RuntimeException {
        InvalidRecord(String message) {
            super(message);
        }
    }

    private final JsonMapper mapper = JsonMapper.builder().build();

    /**
     * A presence.pings.v1 record (contracts/schemas/PlayerPosition.schema.json, design §3.5). The engine needs
     * {@code playerId} and {@code h3} (resolution 9). It also reads {@code deviceSeq} (replay guard),
     * {@code speedKmh} (speed lock), and, until W1 emits PlayerJoined, the interim {@code team} and
     * {@code sanctionVersion}. Other fields are ignored.
     */
    public HexManager.Ping ping(String value) {
        JsonNode body = object(value);
        String playerId = text(body, "playerId");
        String h3 = text(body, "h3");
        if (!H3Cells.isGameCell(h3)) throw new InvalidRecord("h3 is not a resolution-9 cell: " + h3);
        Team team = null;
        if (present(body, "team")) {
            team = Team.parse(text(body, "team"));
            if (team == null) throw new InvalidRecord("team must be RED, BLUE or GREEN");
        }
        Long sanctionVersion = present(body, "sanctionVersion") ? nonNegative(body, "sanctionVersion") : null;
        Long deviceSeq = present(body, "deviceSeq") ? nonNegative(body, "deviceSeq") : null;
        Double speed = null;
        if (present(body, "speedKmh")) {
            JsonNode v = body.get("speedKmh");
            if (!v.isNumber() || v.doubleValue() < 0) throw new InvalidRecord("speedKmh must be a number of at least 0");
            speed = v.doubleValue();
        }
        return new HexManager.Ping(playerId, h3, team, sanctionVersion, deviceSeq, speed);
    }

    /** A hex.owners.v1 record (contracts/schemas/HexOwner.schema.json). */
    public HexManager.Owner owner(String value) {
        JsonNode body = object(value);
        String h3 = text(body, "h3");
        if (!H3Cells.isGameCell(h3)) throw new InvalidRecord("h3 is not a resolution-9 cell: " + h3);
        JsonNode team = body.get("ownerTeam");
        Team owner = null;
        if (team != null && !team.isNull()) {
            owner = Team.parse(team.isString() ? team.stringValue() : null);
            if (owner == null) throw new InvalidRecord("ownerTeam must be RED, BLUE, GREEN or null");
        }
        boolean masked = false;
        if (present(body, "masked")) {
            if (!body.get("masked").isBoolean()) throw new InvalidRecord("masked must be a boolean");
            masked = body.get("masked").booleanValue();
        }
        return new HexManager.Owner(h3, owner, nonNegative(body, "ownerVersion"), masked);
    }

    /**
     * A game.events.v1 record. The engine uses (contracts/schemas, W1 drafts):
     * <ul>
     *   <li>PlayerJoined: the player ({@code playerId}, else {@code aggregateId}) and the team ({@code teamId}, else
     *       {@code team});</li>
     *   <li>PlayerSanctioned: the player and {@code sanctionVersion}; for {@code level} SUSPEND_24H or SUSPEND_7D
     *       also {@code endsAt}, until which the player does not count;</li>
     *   <li>PlayerDeleted (W1 Week 4): the player, and {@code aggregateVersion} as the new sanction version;</li>
     *   <li>CaptureHoldApplied and CaptureHoldReleased (W1 Week 4): the player, {@code proposalId}, and the hold's
     *       {@code until};</li>
     *   <li>HexCaptured: {@code h3}, {@code ownerVersion} and {@code captureId}, only to count it;</li>
     *   <li>CaptureRejected, reason STALE or SANCTIONED: {@code h3}, {@code captureId} and
     *       {@code currentOwnerVersion} (§3.4 step 3);</li>
     *   <li>CaptureReverted (contracts/schemas/CaptureReverted.schema.json): the hex, {@code h3} else
     *       {@code aggregateId}, as on every hex event (§3.4 step 4), and {@code captureId} when present, to count
     *       it once; the restored owner comes on hex.owners.v1.</li>
     * </ul>
     * Every other type is empty.
     */
    public Optional<HexManager.Command> event(String value) {
        JsonNode body = object(value);
        JsonNode type = body.get("type");
        if (type == null || !type.isString()) throw new InvalidRecord("missing type");
        return switch (type.stringValue()) {
            case "PlayerJoined" -> {
                Team team = Team.parse(present(body, "teamId") ? text(body, "teamId") : text(body, "team"));
                if (team == null) throw new InvalidRecord("teamId must be RED, BLUE or GREEN");
                yield Optional.of(new HexManager.PlayerJoined(player(body), team));
            }
            case "PlayerSanctioned" -> {
                boolean suspends = present(body, "level")
                        && text(body, "level").startsWith("SUSPEND_");
                Instant until = suspends ? instant(body, "endsAt") : null;
                yield Optional.of(new HexManager.PlayerSanctioned(player(body), nonNegative(body, "sanctionVersion"),
                        until));
            }
            case "PlayerDeleted" -> Optional.of(new HexManager.PlayerDeleted(player(body),
                    present(body, "aggregateVersion") ? nonNegative(body, "aggregateVersion") : 0));
            case "CaptureHoldApplied" -> Optional.of(new HexManager.CaptureHold(player(body), text(body, "proposalId"),
                    instant(body, "until")));
            case "CaptureHoldReleased" ->
                    Optional.of(new HexManager.CaptureHoldReleased(player(body), text(body, "proposalId")));
            case "HexCaptured" -> Optional.of(new HexManager.HexCaptured(hex(body), nonNegative(body, "ownerVersion"),
                    text(body, "captureId")));
            case "CaptureRejected" -> Optional.of(new HexManager.CaptureRejected(hex(body), text(body, "captureId"),
                    nonNegative(body, "currentOwnerVersion")));
            case "CaptureReverted" -> Optional.of(new HexManager.CaptureReverted(hex(body),
                    present(body, "captureId") ? text(body, "captureId") : null));
            default -> Optional.empty();
        };
    }

    /** GET /v1/hexes/{h3}/live: the hex, and the p99 of its own recent ticks (H6). */
    public String live(HexActor.Live live) {
        HexSnapshot hex = live.hex();
        ObjectNode n = mapper.createObjectNode();
        n.put("h3", hex.h3());
        n.put("region", hex.region());
        team(n, "owner", hex.owner());
        n.put("ownerVersion", hex.ownerVersion());
        n.set("progress", perTeam(hex.progress()));
        n.set("presence", perTeam(hex.presence()));
        n.put("contested", hex.contested());
        n.put("tickP99Ms", live.tickP99Ms());
        n.put("ticks", live.ticks());
        return mapper.writeValueAsString(n);
    }

    private static String player(JsonNode body) {
        return present(body, "playerId") ? text(body, "playerId") : text(body, "aggregateId");
    }

    /** The hex of a hex event: {@code h3}, else {@code aggregateId}; a resolution-9 cell. */
    private static String hex(JsonNode body) {
        String h3 = present(body, "h3") ? text(body, "h3") : text(body, "aggregateId");
        if (!H3Cells.isGameCell(h3)) throw new InvalidRecord("h3 is not a resolution-9 cell: " + h3);
        return h3;
    }

    private static boolean present(JsonNode body, String field) {
        return body.has(field) && !body.get(field).isNull();
    }

    public String progress(HexOutbound.HexProgress p) {
        HexSnapshot hex = p.hex();
        ObjectNode n = mapper.createObjectNode();
        n.put("type", "HexProgress");
        n.put("h3", hex.h3());
        n.put("region", hex.region());
        team(n, "owner", hex.owner());
        n.put("ownerVersion", hex.ownerVersion());
        n.set("progress", perTeam(hex.progress()));
        n.set("presence", perTeam(hex.presence()));
        n.put("contested", hex.contested());
        n.put("version", p.version());
        n.put("occurredAt", p.occurredAt());
        return mapper.writeValueAsString(n);
    }

    public String capture(HexOutbound.CaptureCompleted c) {
        Capture cap = c.capture();
        ObjectNode n = mapper.createObjectNode();
        n.put("type", "CaptureCompleted");
        n.put("commandId", cap.commandId());
        n.put("h3", cap.h3());
        n.put("region", cap.region());
        team(n, "toTeam", cap.toTeam());
        team(n, "fromTeam", cap.fromTeam());
        n.put("seenOwnerVersion", cap.seenOwnerVersion());
        ArrayNode contributors = n.putArray("contributors");
        for (Contributor k : cap.contributors()) {
            contributors.addObject().put("playerId", k.playerId()).put("sanctionVersion", k.sanctionVersion());
        }
        n.put("engineTs", c.engineTs());
        return mapper.writeValueAsString(n);
    }

    public String write(Object value) {
        return mapper.writeValueAsString(value);
    }

    private ObjectNode perTeam(Map<Team, Integer> values) {
        ObjectNode n = mapper.createObjectNode();
        for (Team t : Team.values()) n.put(t.name(), values.getOrDefault(t, 0));
        return n;
    }

    private static void team(ObjectNode n, String field, Team team) {
        if (team == null) n.putNull(field);
        else n.put(field, team.name());
    }

    private JsonNode object(String value) {
        if (value == null) throw new InvalidRecord("empty record");
        JsonNode body;
        try {
            body = mapper.readTree(value);
        } catch (JacksonException e) {
            throw new InvalidRecord("not JSON: " + e.getOriginalMessage());
        }
        if (body == null || !body.isObject()) throw new InvalidRecord("expected a JSON object");
        return body;
    }

    private static String text(JsonNode body, String field) {
        JsonNode v = body.get(field);
        if (v == null || !v.isString() || v.stringValue().isBlank()) throw new InvalidRecord("missing " + field);
        return v.stringValue();
    }

    private static Instant instant(JsonNode body, String field) {
        try {
            return Instant.parse(text(body, field));
        } catch (DateTimeParseException e) {
            throw new InvalidRecord(field + " must be a date-time");
        }
    }

    private static long nonNegative(JsonNode body, String field) {
        JsonNode v = body.get(field);
        if (v == null || !v.isIntegralNumber() || !v.canConvertToLong() || v.longValue() < 0) {
            throw new InvalidRecord(field + " must be an integer of at least 0");
        }
        return v.longValue();
    }
}
