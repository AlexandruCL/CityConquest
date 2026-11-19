package cityconquest.query;

import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
class ReadModels {
    private final DatabaseClient db;
    private final JsonMapper json;

    ReadModels(DatabaseClient db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    DatabaseClient.GenericExecuteSpec query(String sql) { return db.sql(sql); }

    Flux<JsonNode> rows(DatabaseClient.GenericExecuteSpec query) {
        return query.map((row, metadata) -> json.readTree(row.get("body", String.class))).all();
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 3_600_000)
    Mono<Void> prune() {
        return db.sql("""
                  DELETE FROM arena_read.fact
                  WHERE (kind = 'position' AND occurred_at < now() - interval '8 days')
                     OR (kind = 'dlt' AND occurred_at < now() - interval '14 days')
                     OR (kind = 'progress' AND occurred_at < now() - interval '1 day')
                  """).then();
    }

    static final String HEXES = """
            SELECT jsonb_build_object('h3', c.h3,
                  'ownerTeam', o.body->'ownerTeam', 'ownerVersion', COALESCE(o.version, 0),
                  'weight', COALESCE(o.body->'weight', '1'::jsonb),
                  'masked', COALESCE(o.body->'masked', 'false'::jsonb),
                  'progress', COALESCE(p.body->'progress', '{}'::jsonb),
                  'contested', COALESCE(p.body->'contested', 'false'::jsonb))::text AS body
            FROM arena_read.hex c
            LEFT JOIN arena_read.latest o ON o.kind = 'owner' AND o.aggregate_id = c.h3
            LEFT JOIN arena_read.latest p ON p.kind = 'progress' AND p.aggregate_id = c.h3
                        AND p.occurred_at >= now() - interval '1 hour'
                        AND (o.version IS NULL OR
                             CASE WHEN p.body ? 'ownerVersion' THEN (p.body->>'ownerVersion')::bigint = o.version
                                  ELSE p.occurred_at >= o.occurred_at END)
            WHERE c.lon BETWEEN :west AND :east AND c.lat BETWEEN :south AND :north
            ORDER BY c.h3 LIMIT 401
            """;

    static final String PROPOSALS = """
            SELECT (COALESCE(created.body, '{}'::jsonb) || state.body)::text AS body
            FROM arena_read.latest state
            LEFT JOIN LATERAL (
              SELECT body FROM arena_read.fact creation
              WHERE creation.kind = 'proposal' AND creation.aggregate_id = state.aggregate_id
                AND creation.body->>'type' = 'ProposalCreated'
              ORDER BY creation.version LIMIT 1
            ) created ON true
            WHERE state.kind = 'proposal' AND state.occurred_at >= :start
              AND (:status = '' OR state.body->>'status' = :status)
            ORDER BY state.occurred_at DESC, state.aggregate_id LIMIT :limit OFFSET :offset
            """;

    static final String DOMINANCE = """
            WITH ownership AS (
              SELECT aggregate_id AS h3, body->>'toTeam' AS team, occurred_at,
                  lead(occurred_at, 1, :finish) OVER (
                    PARTITION BY aggregate_id ORDER BY occurred_at, version, id
                  ) AS until
              FROM arena_read.fact
              WHERE kind = 'capture' AND body->>'type' IN ('HexCaptured','CaptureReverted')
                AND occurred_at < :finish
            ), durations AS (
              SELECT h3, team,
                sum(extract(epoch FROM least(until, :finish) - greatest(occurred_at, :start))) AS seconds
              FROM ownership WHERE team IS NOT NULL AND until > :start GROUP BY h3, team
            ), shares AS (
              SELECT h3, jsonb_object_agg(team, seconds / nullif(total, 0)) AS value
              FROM (SELECT *, sum(seconds) OVER (PARTITION BY h3) AS total FROM durations) shares
              GROUP BY h3
            ), movements AS (
              SELECT body->>'h3' AS h3,
                lag(body->>'h3') OVER (PARTITION BY aggregate_id ORDER BY occurred_at, version, id) AS previous
              FROM arena_read.fact WHERE kind = 'position' AND occurred_at >= :start AND occurred_at < :finish
            ), counts AS (
              SELECT h3, sum(captures) AS captures, sum(visits) AS visits FROM (
                SELECT h3, 0 AS captures, count(*) AS visits FROM movements WHERE h3 IS DISTINCT FROM previous GROUP BY h3
                UNION ALL
                SELECT aggregate_id AS h3, count(*) AS captures, 0 AS visits FROM arena_read.fact
                WHERE kind = 'capture' AND body->>'type' = 'HexCaptured'
                  AND occurred_at >= :start AND occurred_at < :finish GROUP BY aggregate_id
              ) changes GROUP BY h3
            )
            SELECT jsonb_build_object('h3', COALESCE(shares.h3, counts.h3),
               'timeShare', COALESCE(shares.value, '{}'::jsonb),
               'captures', COALESCE(counts.captures,0), 'visits', COALESCE(counts.visits,0))::text AS body
            FROM shares FULL JOIN counts USING (h3)
            ORDER BY COALESCE(shares.h3, counts.h3)
            """;

    static final String QUALITY = """
            WITH decisions AS (
              SELECT label.day, label.cheating,
                  EXISTS (SELECT 1 FROM arena_read.latest c WHERE kind = 'case'
                  AND c.body->>'day' = label.day::text AND c.body->>'playerId' = label.player_id) AS flagged
              FROM arena_read.detector_label label WHERE label.day BETWEEN :start AND :finish
            ), counts AS (
              SELECT count(*) AS labeled,
                count(*) FILTER (WHERE cheating AND flagged) AS tp,
                count(*) FILTER (WHERE NOT cheating AND flagged) AS fp,
                count(*) FILTER (WHERE cheating AND NOT flagged) AS fn,
                count(*) FILTER (WHERE NOT cheating AND NOT flagged) AS tn
              FROM decisions
            )
            SELECT jsonb_build_object('labeled', labeled, 'truePositives', tp, 'falsePositives', fp,
                'falseNegatives', fn, 'trueNegatives', tn, 'precision', tp::numeric / nullif(tp+fp, 0),
                'recall', tp::numeric / nullif(tp+fn, 0))::text AS body FROM counts
            """;

    static final String MOVEMENT = """
            WITH positions AS (
              SELECT p.*, c.lat, c.lon,
                lag(c.lat) OVER movement AS last_lat, lag(c.lon) OVER movement AS last_lon
              FROM arena_read.fact p JOIN arena_read.hex c ON c.h3 = p.body->>'h3'
              WHERE p.kind = 'position' AND p.aggregate_id = :player AND p.occurred_at >= :start AND p.occurred_at < :finish
              WINDOW movement AS (PARTITION BY (p.occurred_at AT TIME ZONE 'UTC')::date
                                   ORDER BY p.occurred_at, p.version, p.id)
            ), daily AS (
              SELECT (occurred_at AT TIME ZONE 'UTC')::date AS day, count(*) AS positions,
                sum(COALESCE((body->>'distanceM')::double precision,
                    CASE WHEN last_lat IS NULL THEN 0 ELSE 12742000 * asin(sqrt(least(1,
                      sin(radians(lat-last_lat)/2)^2 +
                      cos(radians(lat))*cos(radians(last_lat))*sin(radians(lon-last_lon)/2)^2))) END)) AS distance,
                percentile_cont(0.5) within group (order by (body->>'speedKmh')::double precision) AS p50,
                percentile_cont(0.95) within group (order by (body->>'speedKmh')::double precision) AS p95,
                avg((body->>'accuracyM')::double precision) AS mean_accuracy,
                count(*) FILTER (WHERE body->>'jump' = 'true') AS jumps
              FROM positions
              GROUP BY 1
            ) SELECT jsonb_build_object('day', day, 'positions', positions, 'distance', distance,
                'speedPercentiles', jsonb_build_object('p50', p50, 'p95', p95), 'jumps', jumps,
                'accuracyProfile', jsonb_build_object('meanM', mean_accuracy),
                'priorSanctions', (SELECT count(*) FROM arena_read.fact
                    WHERE kind = 'sanction' AND aggregate_id = :player
                      AND occurred_at < (daily.day + 1)::timestamp AT TIME ZONE 'UTC'))::text AS body
            FROM daily ORDER BY day DESC
            """;
}
