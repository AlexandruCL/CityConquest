package cityconquest.ledger.hex;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Pattern;

import cityconquest.ledger.outbox.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class HexService {
    private static final Logger log = LoggerFactory.getLogger(HexService.class);

    /** ownerTeam is null for a hex nobody owns; it is serialized as JSON null, key present. */
    public record HexView(String h3, String ownerTeam, long ownerVersion, BigDecimal weight, boolean masked) {
        public HexView {
            weight = plain(weight); // JSON writes 1, 0.5, 2.75, 10: never 1.00 or 1E+1
        }
    }

    /** Trailing zeros stripped and a non-negative scale, so a JSON number is a plain decimal. */
    public static BigDecimal plain(BigDecimal x) {
        return new BigDecimal(x.stripTrailingZeros().toPlainString());
    }

    private static final Pattern H3 = Pattern.compile("^[0-9a-f]{15}$");
    private static final Pattern PROPOSAL_ID = Pattern.compile("^prop_[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
    private static final RowMapper<HexView> HEX_VIEW = (rs, n) -> new HexView(rs.getString("h3"), rs.getString("owner_team"),
            rs.getLong("owner_version"), rs.getBigDecimal("weight"), rs.getBoolean("masked"));

    private final JdbcClient jdbc;
    private final OutboxWriter outbox;
    private final JsonMapper json;

    HexService(JdbcClient jdbc, OutboxWriter outbox, JsonMapper json) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.json = json;
    }

    /** Read only: an unknown hex answers with the defaults and no row is created. */
    public HexView find(String h3) {
        return read(h3).orElse(new HexView(h3, null, 0, BigDecimal.ONE, false));
    }

    /** One transaction: dedupe, then the current HexOwner again, owner_version unchanged. No hex row, nothing written. */
    @Transactional
    public void resync(ResyncHex cmd) {
        int fresh = jdbc.sql("INSERT INTO processed_command (command_id) VALUES (:id) ON CONFLICT DO NOTHING")
                .param("id", cmd.commandId()).update();
        if (fresh == 0) {
            return; // duplicate
        }
        Optional<HexView> hex = read(cmd.h3());
        if (hex.isEmpty()) {
            log.info("resync of unknown hex {} (command {}): nothing to write", cmd.h3(), cmd.commandId());
            return;
        }
        HexView h = hex.get();
        ObjectNode owner = json.createObjectNode();
        owner.put("h3", h.h3());
        owner.put("ownerTeam", h.ownerTeam());
        owner.put("ownerVersion", h.ownerVersion());
        owner.put("weight", h.weight());
        owner.put("masked", h.masked());
        outbox.append("HexOwner", h.h3(), h.h3(), h.ownerVersion(), owner);
    }

    /**
     * Mask or unmask 1 to 30 hexes in one transaction. Everything is validated before any write. Unchanged hexes write nothing;
     * a changed one gets owner_version + 1, HexMasked and HexOwner. reason is TRANSIT, UNSAFE or PRIVATE when masking, null when unmasking.
     */
    @Transactional
    public void setMasked(List<String> h3s, boolean masked, String reason, String proposalId) {
        if (masked ? reason == null || !List.of("TRANSIT", "UNSAFE", "PRIVATE").contains(reason) : reason != null) {
            throw new IllegalArgumentException("reason must be TRANSIT, UNSAFE or PRIVATE when masking and null when unmasking: " + reason);
        }
        for (String h3 : validate(h3s, proposalId)) {
            HexView before = lock(h3);
            if (before.masked() == masked) {
                continue;
            }
            long version = jdbc.sql("UPDATE hex SET masked = :masked, owner_version = owner_version + 1 WHERE h3 = :h3 RETURNING owner_version")
                    .param("masked", masked).param("h3", h3).query(Long.class).single();
            ObjectNode event = event("HexMasked", h3, version, before, proposalId);
            event.put("masked", masked);
            event.put("reason", reason);
            publish(event, new HexView(h3, before.ownerTeam(), version, before.weight(), masked));
        }
    }

    /**
     * Set the weight (0.25 to 3, at most 2 decimals) of 1 to 30 hexes until a future instant, after which points count it as 1;
     * same rules as setMasked, event HexWeightChanged.
     */
    @Transactional
    public void setWeight(List<String> h3s, BigDecimal weight, Instant until, String proposalId) {
        if (weight == null || weight.compareTo(new BigDecimal("0.25")) < 0 || weight.compareTo(new BigDecimal(3)) > 0
                || weight.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("weight must be 0.25 to 3 with at most 2 decimals: " + weight);
        }
        if (until == null || !until.isAfter(Instant.now())) {
            throw new IllegalArgumentException("until must be a future instant: " + until);
        }
        for (String h3 : validate(h3s, proposalId)) {
            HexView before = lock(h3);
            Instant oldUntil = jdbc.sql("SELECT bonus_until FROM hex WHERE h3 = :h3").param("h3", h3)
                    .query((rs, n) -> Optional.ofNullable(rs.getTimestamp(1)).map(java.sql.Timestamp::toInstant)).single().orElse(null);
            if (before.weight().compareTo(weight) == 0 && until.equals(oldUntil)) {
                continue;
            }
            long version = jdbc.sql("""
                    UPDATE hex SET weight = :weight, bonus_until = :until, owner_version = owner_version + 1
                    WHERE h3 = :h3 RETURNING owner_version""")
                    .param("weight", weight).param("until", java.sql.Timestamp.from(until)).param("h3", h3)
                    .query(Long.class).single();
            ObjectNode event = event("HexWeightChanged", h3, version, before, proposalId);
            event.put("weight", plain(weight));
            event.put("previousWeight", before.weight());
            event.put("until", until.toString());
            publish(event, new HexView(h3, before.ownerTeam(), version, weight, before.masked()));
        }
    }

    /**
     * Minute-job step: a hex whose bonus_until is more than 5 minutes before now goes back to weight 1 and bonus_until null, so
     * the last bonus minute is awarded first. At most 100 hexes in h3 order, rows another instance holds are skipped. A hex
     * already at weight 1 only loses bonus_until and sends nothing. Returns how many hexes it looked at.
     */
    @Transactional
    public int resetExpiredWeights(Instant now) {
        List<HexView> due = jdbc.sql("""
                SELECT h3, owner_team, owner_version, weight, masked FROM hex
                WHERE bonus_until < :cutoff ORDER BY h3 LIMIT 100 FOR UPDATE SKIP LOCKED""")
                .param("cutoff", java.sql.Timestamp.from(now.minus(5, java.time.temporal.ChronoUnit.MINUTES)))
                .query(HEX_VIEW).list();
        for (HexView before : due) {
            if (before.weight().compareTo(BigDecimal.ONE) == 0) {
                jdbc.sql("UPDATE hex SET bonus_until = NULL WHERE h3 = :h3").param("h3", before.h3()).update();
                continue;
            }
            long version = jdbc.sql("""
                    UPDATE hex SET weight = 1, bonus_until = NULL, owner_version = owner_version + 1
                    WHERE h3 = :h3 RETURNING owner_version""").param("h3", before.h3()).query(Long.class).single();
            ObjectNode event = event("HexWeightChanged", before.h3(), version, before, null);
            event.put("weight", BigDecimal.ONE);
            event.put("previousWeight", before.weight());
            event.putNull("until");
            publish(event, new HexView(before.h3(), before.ownerTeam(), version, BigDecimal.ONE, before.masked()));
        }
        if (!due.isEmpty()) {
            log.info("{} hexes had their bonus weight ended", due.size());
        }
        return due.size();
    }

    /**
     * 1 to 30 entries, each 15 lowercase hex digits and at least resolution 6, proposalId null or prop_ + UUID.
     * Duplicates collapse: the result is what applying the entries one after the other gives. Sorted, so concurrent
     * calls lock hex rows in the same order.
     */
    private static Collection<String> validate(List<String> h3s, String proposalId) {
        if (h3s == null || h3s.isEmpty() || h3s.size() > 30) {
            throw new IllegalArgumentException("1 to 30 hexes are required");
        }
        for (String h3 : h3s) {
            if (h3 == null || !H3.matcher(h3).matches()) {
                throw new IllegalArgumentException("not an h3 index: " + h3);
            }
            Region.of(h3); // throws for a resolution coarser than the region
        }
        if (proposalId != null && !PROPOSAL_ID.matcher(proposalId).matches()) {
            throw new IllegalArgumentException("not a proposal id: " + proposalId);
        }
        return new TreeSet<>(h3s);
    }

    /** Creates the row if missing, then locks it. */
    private HexView lock(String h3) {
        jdbc.sql("INSERT INTO hex (h3) VALUES (:h3) ON CONFLICT DO NOTHING").param("h3", h3).update();
        return jdbc.sql("SELECT h3, owner_team, owner_version, weight, masked FROM hex WHERE h3 = :h3 FOR UPDATE")
                .param("h3", h3).query(HEX_VIEW).single();
    }

    private ObjectNode event(String type, String h3, long version, HexView before, String proposalId) {
        ObjectNode e = json.createObjectNode();
        e.put("type", type);
        e.put("aggregateId", h3);
        e.put("aggregateVersion", version);
        e.put("h3", h3);
        e.put("region", Region.of(h3));
        e.put("ownerTeam", before.ownerTeam());
        e.put("ownerVersion", version);
        e.put("proposalId", proposalId);
        return e;
    }

    private void publish(ObjectNode event, HexView after) {
        outbox.append(event.get("type").asString(), event.get("region").asString(), after.h3(), after.ownerVersion(), event);
        ObjectNode owner = json.createObjectNode();
        owner.put("h3", after.h3());
        owner.put("ownerTeam", after.ownerTeam());
        owner.put("ownerVersion", after.ownerVersion());
        owner.put("weight", after.weight());
        owner.put("masked", after.masked());
        outbox.append("HexOwner", after.h3(), after.h3(), after.ownerVersion(), owner);
    }

    private Optional<HexView> read(String h3) {
        return jdbc.sql("SELECT h3, owner_team, owner_version, weight, masked FROM hex WHERE h3 = :h3")
                .param("h3", h3)
                .query(HEX_VIEW)
                .optional();
    }
}
