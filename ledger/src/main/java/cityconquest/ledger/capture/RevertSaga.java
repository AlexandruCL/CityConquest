package cityconquest.ledger.capture;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import cityconquest.ledger.hex.HexService;
import cityconquest.ledger.hex.Region;
import cityconquest.ledger.outbox.OutboxWriter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reverts the accepted captures a SANCTION approval leaves without a clean contributor. Runs inside the approve
 * transaction, after the sanction_version bumps. All capture rows are locked first, then their hex rows in h3 order, then the first change is made.
 */
@Component
public class RevertSaga {
    private record Cap(String id, String h3, String fromTeam, String toTeam, JsonNode contributors, OffsetDateTime engineTs,
            long version) {}

    private final JdbcClient jdbc;
    private final OutboxWriter outbox;
    private final JsonMapper json;

    RevertSaga(JdbcClient jdbc, OutboxWriter outbox, JsonMapper json) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void run(String proposalId, List<String> sanctioned, Instant now) {
        OffsetDateTime startsAt = now.atOffset(ZoneOffset.UTC);
        Set<String> sanctionedSet = new HashSet<>(sanctioned);

        // One capture naming two sanctioned players is found twice and reverted once.
        Map<String, Cap> scan = new LinkedHashMap<>();
        for (String player : sanctioned) {
            jdbc.sql("""
                    SELECT id, h3, from_team, to_team, contributors::text, engine_ts, version FROM capture
                    WHERE status = 'ACCEPTED' AND engine_ts >= :startsAt
                      AND contributors @> jsonb_build_array(jsonb_build_object('playerId', CAST(:player AS text)))
                    ORDER BY engine_ts, id FOR UPDATE""")
                    .param("startsAt", startsAt).param("player", player)
                    .query((rs, n) -> new Cap(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                            json.readTree(rs.getString(5)), rs.getObject(6, OffsetDateTime.class), rs.getLong(7)))
                    .list().forEach(c -> scan.putIfAbsent(c.id(), c));
        }
        // Hex rows in h3 order, the order HexService locks them, so a mask or weight approval on the same hexes cannot deadlock with this.
        jdbc.sql("SELECT h3 FROM hex WHERE h3 = ANY(:h3s) ORDER BY h3 FOR UPDATE")
                .param("h3s", scan.values().stream().map(Cap::h3).distinct().toArray(String[]::new)).query(String.class).list();
        scan.values().stream()
                .sorted(java.util.Comparator.comparing(Cap::engineTs).thenComparing(Cap::id))
                .forEach(c -> revert(c, sanctionedSet, proposalId));
    }

    private void revert(Cap c, Set<String> sanctioned, String proposalId) {
        Map<String, Long> stored = new HashMap<>();
        var named = new TreeSet<String>();
        c.contributors().forEach(x -> {
            String id = x.path("playerId").asString();
            if (sanctioned.contains(id)) {
                named.add(id);
            } else {
                stored.put(id, x.path("sanctionVersion").asLong());
            }
        });
        if (!stored.isEmpty()) {
            Map<String, Long> current = new HashMap<>();
            jdbc.sql("SELECT id, sanction_version FROM player WHERE id = ANY(:ids)")
                    .param("ids", stored.keySet().toArray(String[]::new))
                    .query((rs, n) -> current.put(rs.getString(1), rs.getLong(2))).list();
            Set<String> held = new HashSet<>(jdbc.sql("""
                    SELECT DISTINCT player_id FROM capture_hold
                    WHERE player_id = ANY(:ids) AND starts_at <= :ts AND until > :ts""")
                    .param("ids", stored.keySet().toArray(String[]::new)).param("ts", c.engineTs())
                    .query(String.class).list());
            // A player without a row is clean.
            boolean clean = stored.entrySet().stream()
                    .anyMatch(e -> current.getOrDefault(e.getKey(), e.getValue()).equals(e.getValue())
                            && !held.contains(e.getKey()));
            if (clean) {
                return;
            }
        }

        jdbc.sql("UPDATE capture SET status = 'REVERTED' WHERE id = :id").param("id", c.id()).update();
        List<Object[]> restored = jdbc.sql("""
                UPDATE hex SET owner_team = :from, owner_version = owner_version + 1, captured_at = null
                WHERE h3 = :h3 AND owner_version = :version
                RETURNING owner_team, owner_version, weight, masked""")
                .param("from", c.fromTeam()).param("h3", c.h3()).param("version", c.version())
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getLong(2), HexService.plain(rs.getBigDecimal(3)), rs.getBoolean(4)}).list();
        boolean didRestore = !restored.isEmpty();
        Object[] hex = didRestore ? restored.getFirst()
                : jdbc.sql("SELECT owner_team, owner_version, weight, masked FROM hex WHERE h3 = :h3").param("h3", c.h3())
                        .query((rs, n) -> new Object[] {rs.getString(1), rs.getLong(2), HexService.plain(rs.getBigDecimal(3)), rs.getBoolean(4)})
                        .single();

        ObjectNode reverted = json.createObjectNode();
        reverted.put("type", "CaptureReverted");
        reverted.put("aggregateId", c.h3());
        reverted.put("aggregateVersion", c.version());
        reverted.put("captureId", c.id());
        reverted.put("h3", c.h3());
        reverted.put("region", Region.of(c.h3()));
        reverted.put("revertedTeam", c.toTeam());
        putTeam(reverted, (String) hex[0]);
        reverted.put("ownerVersion", (Long) hex[1]);
        reverted.put("restored", didRestore);
        reverted.put("reason", "SANCTIONED");
        reverted.set("playerIds", json.valueToTree(new ArrayList<>(named)));
        reverted.put("proposalId", proposalId);
        outbox.append("CaptureReverted", Region.of(c.h3()), c.h3(), c.version(), reverted);

        if (didRestore) {
            ObjectNode owner = json.createObjectNode();
            owner.put("h3", c.h3());
            putTeam(owner, (String) hex[0]);
            owner.put("ownerVersion", (Long) hex[1]);
            owner.put("weight", (java.math.BigDecimal) hex[2]);
            owner.put("masked", (Boolean) hex[3]);
            outbox.append("HexOwner", c.h3(), c.h3(), (Long) hex[1], owner);
        }
    }

    private static void putTeam(ObjectNode node, String team) {
        if (team == null) {
            node.putNull("ownerTeam");
        } else {
            node.put("ownerTeam", team);
        }
    }
}
