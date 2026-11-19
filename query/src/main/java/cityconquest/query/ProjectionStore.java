package cityconquest.query;

import java.time.ZoneOffset;

import com.uber.h3core.H3Core;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

@Component
class ProjectionStore {
    private final DatabaseClient db;
    private final TransactionalOperator tx;
    private final H3Core h3;

    ProjectionStore(DatabaseClient db, TransactionalOperator tx, H3Core h3) {
        this.db = db;
        this.tx = tx;
        this.h3 = h3;
    }

    Mono<Boolean> apply(ArenaEvent event) {
        // Return the result after commit. Downstream changes must never observe an uncommitted projection.
        return tx.execute(ignored -> insertFact(event).flatMap(inserted -> {
            if (inserted == 0) return Mono.just(false);
            Mono<Long> latest = event.latest() ? updateLatest(event) : Mono.just(1L);
            return latest.flatMap(updated -> {
                if (updated == 0) return Mono.just(false);
                Mono<Void> cell = event.hex() == null ? Mono.empty() : insertCell(event.hex()).then();
                Mono<Void> revision = event.ranking() ? db.sql("""
                        UPDATE arena_read.ranking_revision SET revision = revision + 1 WHERE singleton
                        """).then() : Mono.empty();
                return cell.then(revision).thenReturn(true);
            });
        })).single();
    }

    private Mono<Long> insertFact(ArenaEvent event) {
        return bind(db.sql("""
                INSERT INTO arena_read.fact (kind, id, aggregate_id, version, occurred_at, body)
                VALUES (:kind, :id, :aggregate, :version, :at, CAST(:body AS jsonb))
                ON CONFLICT DO NOTHING
                """), event).bind("id", event.id()).fetch().rowsUpdated();
    }

    private Mono<Long> updateLatest(ArenaEvent event) {
        return bind(db.sql("""
                INSERT INTO arena_read.latest AS target (kind, aggregate_id, version, occurred_at, body)
                VALUES (:kind, :aggregate, :version, :at, CAST(:body AS jsonb))
                ON CONFLICT (kind, aggregate_id) DO UPDATE
                   SET version = excluded.version,
                       occurred_at = excluded.occurred_at,
                       body = CASE WHEN excluded.kind = 'proposal'
                                   THEN target.body || excluded.body ELSE excluded.body END
                WHERE excluded.version > target.version
                """), event).fetch().rowsUpdated();
    }

    private Mono<Long> insertCell(String cell) {
        var center = h3.cellToLatLng(cell);
        return db.sql("""
                INSERT INTO arena_read.hex (h3, lon, lat) VALUES (:hex, :lon, :lat)
                ON CONFLICT DO NOTHING
                """).bind("hex", cell).bind("lon", center.lng).bind("lat", center.lat).fetch().rowsUpdated();
    }

    private DatabaseClient.GenericExecuteSpec bind(DatabaseClient.GenericExecuteSpec statement, ArenaEvent event) {
        return statement.bind("kind", event.kind()).bind("aggregate", event.aggregate())
                .bind("version", event.version()).bind("at", event.occurred().atOffset(ZoneOffset.UTC))
                .bind("body", event.body().toString());
    }
}
