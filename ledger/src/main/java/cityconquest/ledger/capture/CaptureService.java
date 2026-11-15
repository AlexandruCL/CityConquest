package cityconquest.ledger.capture;

import java.time.OffsetDateTime;

import cityconquest.ledger.outbox.OutboxWriter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Service
public class CaptureService {
    private record Updated(long ownerVersion, int weight, boolean masked) {}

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
        jdbc.sql("INSERT INTO hex (h3) VALUES (:h3) ON CONFLICT DO NOTHING").param("h3", cmd.h3()).update();

        var updated = jdbc.sql("""
                UPDATE hex SET owner_team = :team, owner_version = owner_version + 1, captured_at = now()
                WHERE h3 = :h3 AND owner_version = :seen AND masked = false
                RETURNING owner_version, weight, masked""")
                .param("team", cmd.toTeam()).param("h3", cmd.h3()).param("seen", cmd.seenOwnerVersion())
                .query((rs, n) -> new Updated(rs.getLong(1), rs.getInt(2), rs.getBoolean(3)))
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
        cmd.contributors().forEach(c -> contributors.add(c.playerId()));

        jdbc.sql("""
                INSERT INTO capture (id, h3, from_team, to_team, contributors, engine_ts, status, version)
                VALUES (:id, :h3, :from, :to, CAST(:contributors AS jsonb), :engineTs, 'ACCEPTED', :version)""")
                .param("id", cmd.commandId()).param("h3", cmd.h3())
                .param("from", cmd.fromTeam()).param("to", cmd.toTeam())
                .param("contributors", json.writeValueAsString(cmd.contributors()))
                .param("engineTs", OffsetDateTime.parse(cmd.engineTs()))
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
}
