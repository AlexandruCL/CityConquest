package cityconquest.ledger.capture;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import cityconquest.ledger.hex.HexService;
import cityconquest.ledger.outbox.OutboxWriter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Service
public class CaptureService {
    private record Updated(long ownerVersion, java.math.BigDecimal weight, boolean masked) {}

    private final JdbcClient jdbc;
    private final OutboxWriter outbox;
    private final JsonMapper json;

    CaptureService(JdbcClient jdbc, OutboxWriter outbox, JsonMapper json) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.json = json;
    }

    /** One transaction: dedupe, versioned flip, capture row, outbox rows. Callable directly. */
    @Transactional
    public void capture(CaptureCommand cmd) {
        int fresh = jdbc.sql("INSERT INTO processed_command (command_id) VALUES (:id) ON CONFLICT DO NOTHING")
                .param("id", cmd.commandId()).update();
        if (fresh == 0) {
            return; // duplicate
        }
        OffsetDateTime engineTs = OffsetDateTime.parse(cmd.engineTs());

        // Fencing: lock the contributors' player rows (FOR SHARE) before touching hex; sanction approve uses the same order.
        String[] ids = cmd.contributors().stream().map(CaptureCommand.Contributor::playerId).toArray(String[]::new);
        Map<String, Long> sanctionVersions = new HashMap<>();
        Set<String> deleted = new HashSet<>();
        jdbc.sql("SELECT id, sanction_version, status FROM player WHERE id = ANY(:ids) ORDER BY id FOR SHARE")
                .param("ids", ids)
                .query((rs, n) -> {
                    if (rs.getString(3).equals("DELETED")) {
                        deleted.add(rs.getString(1));
                    }
                    return sanctionVersions.put(rs.getString(1), rs.getLong(2));
                }).list();
        Set<String> held = new HashSet<>(jdbc.sql("""
                SELECT DISTINCT player_id FROM capture_hold
                WHERE player_id = ANY(:ids) AND starts_at <= :ts AND until > :ts""")
                .param("ids", ids).param("ts", engineTs).query(String.class).list());
        // A suspended player's sanction_version is not newer than the engine's after the engine re-adds them, so fence by the sanction itself.
        held.addAll(jdbc.sql("""
                SELECT DISTINCT player_id FROM sanction
                WHERE player_id = ANY(:ids) AND level IN ('SUSPEND_24H','SUSPEND_7D')
                  AND starts_at <= :ts AND ends_at > :ts""")
                .param("ids", ids).param("ts", engineTs).query(String.class).list());
        var fenced = new TreeSet<String>();
        List<CaptureCommand.Contributor> remaining = cmd.contributors().stream().filter(c -> {
            boolean f = sanctionVersions.getOrDefault(c.playerId(), 0L) > c.sanctionVersion() || held.contains(c.playerId())
                    || deleted.contains(c.playerId());
            if (f) {
                fenced.add(c.playerId());
            }
            return !f;
        }).toList();

        jdbc.sql("INSERT INTO hex (h3) VALUES (:h3) ON CONFLICT DO NOTHING").param("h3", cmd.h3()).update();

        if (!fenced.isEmpty() && remaining.isEmpty()) {
            refuseSanctioned(cmd, fenced);
            return;
        }

        var updated = jdbc.sql("""
                UPDATE hex SET owner_team = :team, owner_version = owner_version + 1, captured_at = now()
                WHERE h3 = :h3 AND owner_version = :seen AND masked = false
                RETURNING owner_version, weight, masked""")
                .param("team", cmd.toTeam()).param("h3", cmd.h3()).param("seen", cmd.seenOwnerVersion())
                .query((rs, n) -> new Updated(rs.getLong(1), HexService.plain(rs.getBigDecimal(2)), rs.getBoolean(3)))
                .optional();

        if (updated.isEmpty()) {
            long current = jdbc.sql("SELECT owner_version FROM hex WHERE h3 = :h3").param("h3", cmd.h3())
                    .query(Long.class).single();
            ObjectNode rejected = json.createObjectNode();
            rejected.put("type", "CaptureRejected");
            rejected.put("aggregateId", cmd.h3());
            rejected.put("aggregateVersion", current);
            rejected.put("captureId", cmd.commandId());
            rejected.put("h3", cmd.h3());
            rejected.put("region", cmd.region());
            rejected.put("reason", "STALE");
            rejected.put("currentOwnerVersion", current);
            outbox.append("CaptureRejected", cmd.region(), cmd.h3(), current, rejected);
            return;
        }

        var hex = updated.get();
        long version = hex.ownerVersion();
        ArrayNode contributors = json.createArrayNode();
        remaining.forEach(c -> contributors.add(c.playerId()));

        jdbc.sql("""
                INSERT INTO capture (id, h3, from_team, to_team, contributors, engine_ts, status, version)
                VALUES (:id, :h3, :from, :to, CAST(:contributors AS jsonb), :engineTs, 'ACCEPTED', :version)""")
                .param("id", cmd.commandId()).param("h3", cmd.h3())
                .param("from", cmd.fromTeam()).param("to", cmd.toTeam())
                .param("contributors", json.writeValueAsString(remaining))
                .param("engineTs", engineTs)
                .param("version", version)
                .update();

        ObjectNode captured = json.createObjectNode();
        captured.put("type", "HexCaptured");
        captured.put("aggregateId", cmd.h3());
        captured.put("aggregateVersion", version);
        captured.put("captureId", cmd.commandId());
        captured.put("h3", cmd.h3());
        captured.put("region", cmd.region());
        captured.put("fromTeam", cmd.fromTeam());
        captured.put("toTeam", cmd.toTeam());
        captured.put("ownerVersion", version);
        captured.set("contributors", contributors);
        captured.put("engineTs", cmd.engineTs());
        outbox.append("HexCaptured", cmd.region(), cmd.h3(), version, captured);

        ObjectNode owner = json.createObjectNode();
        owner.put("h3", cmd.h3());
        owner.put("ownerTeam", cmd.toTeam());
        owner.put("ownerVersion", version);
        owner.put("weight", hex.weight());
        owner.put("masked", hex.masked());
        outbox.append("HexOwner", cmd.h3(), cmd.h3(), version, owner);
    }

    /** Every contributor fenced: owner unchanged, owner_version + 1, CaptureRejected SANCTIONED and a HexOwner. */
    private void refuseSanctioned(CaptureCommand cmd, Set<String> fenced) {
        Object[] h = jdbc.sql("""
                UPDATE hex SET owner_version = owner_version + 1 WHERE h3 = :h3
                RETURNING owner_team, owner_version, weight, masked""")
                .param("h3", cmd.h3())
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getLong(2), HexService.plain(rs.getBigDecimal(3)), rs.getBoolean(4)})
                .single();
        long version = (Long) h[1];

        ObjectNode rejected = json.createObjectNode();
        rejected.put("type", "CaptureRejected");
        rejected.put("aggregateId", cmd.h3());
        rejected.put("aggregateVersion", version);
        rejected.put("captureId", cmd.commandId());
        rejected.put("h3", cmd.h3());
        rejected.put("region", cmd.region());
        rejected.put("reason", "SANCTIONED");
        rejected.put("currentOwnerVersion", version);
        ArrayNode players = rejected.putArray("fencedPlayers");
        fenced.forEach(players::add);
        outbox.append("CaptureRejected", cmd.region(), cmd.h3(), version, rejected);

        ObjectNode owner = json.createObjectNode();
        owner.put("h3", cmd.h3());
        owner.put("ownerTeam", (String) h[0]);
        owner.put("ownerVersion", version);
        owner.put("weight", (java.math.BigDecimal) h[2]);
        owner.put("masked", (Boolean) h[3]);
        outbox.append("HexOwner", cmd.h3(), cmd.h3(), version, owner);
    }
}
