package cityconquest.ledger.housekeeping;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import cityconquest.ledger.outbox.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Step of the minute job: a PENDING proposal more than 7 days old becomes EXPIRED. Its own bean, so the transaction proxy applies. */
@Component
public class ProposalExpiry {
    private static final Logger log = LoggerFactory.getLogger(ProposalExpiry.class);

    private record Pending(String id, String type, long version) {}

    private final JdbcClient jdbc;
    private final OutboxWriter outbox;
    private final JsonMapper json;

    ProposalExpiry(JdbcClient jdbc, OutboxWriter outbox, JsonMapper json) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.json = json;
    }

    /** One transaction, at most 100 proposals created strictly before now - 7 days. Rows another instance holds are skipped. Returns how many expired. */
    @Transactional
    public int expire(Instant now) {
        List<Pending> due = jdbc.sql("""
                SELECT id, type, version FROM proposal
                WHERE status = 'PENDING' AND created_at < :cutoff
                ORDER BY created_at, id LIMIT 100 FOR UPDATE SKIP LOCKED""")
                .param("cutoff", Timestamp.from(now.minus(7, ChronoUnit.DAYS)))
                .query((rs, n) -> new Pending(rs.getString(1), rs.getString(2), rs.getLong(3))).list();
        for (Pending p : due) {
            long version = p.version() + 1;
            jdbc.sql("UPDATE proposal SET status = 'EXPIRED', version = :v, decided_by = NULL WHERE id = :id")
                    .param("v", version).param("id", p.id()).update();
            ObjectNode e = json.createObjectNode();
            e.put("type", "ProposalExpired");
            e.put("aggregateId", p.id());
            e.put("aggregateVersion", version);
            e.put("proposalId", p.id());
            e.put("proposalType", p.type());
            e.put("status", "EXPIRED");
            e.put("occurredAt", now.truncatedTo(ChronoUnit.MILLIS).toString());
            outbox.append("ProposalExpired", p.id(), p.id(), version, e);
        }
        if (!due.isEmpty()) {
            log.info("{} pending proposals expired", due.size());
        }
        return due.size();
    }
}
