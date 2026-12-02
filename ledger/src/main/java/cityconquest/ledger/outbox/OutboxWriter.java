package cityconquest.ledger.outbox;

import java.sql.Types;
import java.time.Instant;
import java.util.UUID;

import cityconquest.ledger.trace.Traceparent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Appends to the outbox (domain_event) inside the caller's transaction; the relay publishes later. */
@Component
public class OutboxWriter {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    OutboxWriter(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** A payload with a "type" field is an event envelope: the writer adds its eventId and ledgerTs. HexOwner has neither. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String type, String key, String aggregateId, long aggregateVersion, ObjectNode payload) {
        String eventId = UUID.randomUUID().toString();
        if (payload.has("type")) {
            payload.put("eventId", eventId);
            payload.put("ledgerTs", Instant.now().toString());
        }
        jdbc.sql("""
                INSERT INTO domain_event (event_id, aggregate_id, aggregate_version, type, key, payload, traceparent)
                VALUES (:eventId, :aggregateId, :version, :type, :key, CAST(:payload AS jsonb), :traceparent)""")
                .param("eventId", eventId)
                .param("aggregateId", aggregateId)
                .param("version", aggregateVersion)
                .param("type", type)
                .param("key", key)
                .param("payload", json.writeValueAsString(payload))
                .param("traceparent", Traceparent.current(), Types.VARCHAR) // null outside a request, record or tick
                .update();
    }
}
