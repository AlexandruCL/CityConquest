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
            SELECT body::text AS body FROM arena_read.proposal_view
            WHERE occurred_at >= :start AND (:status = '' OR body->>'status' = :status)
            ORDER BY occurred_at DESC, proposal_id LIMIT :limit OFFSET :offset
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

    /**
     * The match recap of one UTC day [start, finish): each team's points and hexes held at the end of the day, the top 5
     * players by captures that day (a capture reverted by the end of the day does not count), the hex whose owner changed
     * most often that day, and the proposals approved that day by type.
     */
    static final String RECAP = """
            WITH teams(team) AS (VALUES ('RED'), ('BLUE'), ('GREEN')),
            owners AS (
              SELECT DISTINCT ON (aggregate_id) aggregate_id AS h3,
                CASE WHEN body->>'type' = 'HexCaptured' THEN body->>'toTeam' ELSE body->>'ownerTeam' END AS team
              FROM arena_read.fact
              WHERE kind = 'capture' AND body->>'type' IN ('HexCaptured', 'CaptureReverted') AND occurred_at < :finish
              ORDER BY aggregate_id, occurred_at DESC, version DESC, id DESC
            ), points AS (
              SELECT body->>'teamId' AS team, sum((body->>'points')::numeric) AS points
              FROM arena_read.fact WHERE kind = 'points' AND occurred_at < :finish GROUP BY 1
            ), reverted AS (
              SELECT body->>'captureId' AS capture_id FROM arena_read.fact
              WHERE kind = 'capture' AND body->>'type' = 'CaptureReverted' AND occurred_at < :finish
            ), captures AS (
              SELECT player, count(*) AS captures FROM arena_read.fact f,
                jsonb_array_elements_text(f.body->'contributors') AS player
              WHERE f.kind = 'capture' AND f.body->>'type' = 'HexCaptured'
                AND f.occurred_at >= :start AND f.occurred_at < :finish
                AND f.body->>'captureId' NOT IN (SELECT capture_id FROM reverted)
              GROUP BY player ORDER BY captures DESC, player LIMIT 5
            ), changes AS (
              SELECT aggregate_id AS h3, count(*) AS changes FROM arena_read.fact
              WHERE kind = 'capture' AND (body->>'type' = 'HexCaptured'
                  OR body->>'type' = 'CaptureReverted' AND body->>'restored' = 'true')
                AND occurred_at >= :start AND occurred_at < :finish
              GROUP BY 1 ORDER BY changes DESC, h3 LIMIT 1
            ), approved AS (
              SELECT body->>'proposalType' AS type, count(*) AS n FROM arena_read.fact
              WHERE kind = 'proposal' AND body->>'type' = 'ProposalApproved'
                AND occurred_at >= :start AND occurred_at < :finish
              GROUP BY 1
            )
            SELECT jsonb_build_object(
              'day', :day,
              'teams', (SELECT jsonb_agg(jsonb_build_object('team', t.team, 'points', COALESCE(p.points, 0),
                  'hexesHeld', (SELECT count(*) FROM owners o WHERE o.team = t.team)) ORDER BY t.team) FROM teams t
                  LEFT JOIN points p ON p.team = t.team),
              'topPlayers', COALESCE((SELECT jsonb_agg(jsonb_build_object('playerId', player, 'captures', captures)
                  ORDER BY captures DESC, player) FROM captures), '[]'::jsonb),
              'mostChangedHex', (SELECT jsonb_build_object('h3', h3, 'ownershipChanges', changes) FROM changes),
              'approvedProposals', COALESCE((SELECT jsonb_object_agg(type, n) FROM approved), '{}'::jsonb)
            )::text AS body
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
