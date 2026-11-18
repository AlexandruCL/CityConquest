package cityconquest.query;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Component
class Rankings {
    record Score(String id, double score) {}
    record Entry(int rank, String id, double score) {}

    private static final String REVISION = "cc:{rankings}:revision";
    private static final String TEAMS = "cc:{rankings}:teams";
    private static final String PLAYERS = "cc:{rankings}:players";
    private static final String MARKER = "";
    private static final RedisScript<Long> REPLACE = RedisScript.of("""
            if redis.call('EXISTS', KEYS[1], KEYS[2]) ~= 2 then return 0 end
            local old = redis.call('GET', KEYS[5])
            local version = ARGV[1]
            if old and (#old > #version or (#old == #version and old > version)) then return 1 end
            redis.call('RENAME', KEYS[1], KEYS[3])
            redis.call('RENAME', KEYS[2], KEYS[4])
            redis.call('ZREM', KEYS[3], '')
            redis.call('ZREM', KEYS[4], '')
            redis.call('PERSIST', KEYS[3])
            redis.call('PERSIST', KEYS[4])
            redis.call('SET', KEYS[5], ARGV[1])
            return 1
            """, Long.class);

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> READ = RedisScript.of("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return {} end
            local scores = redis.call('ZREVRANGE', KEYS[2], 0, tonumber(ARGV[2]) - 1, 'WITHSCORES')
            table.insert(scores, 1, 'valid')
            return scores
            """, List.class);

    private static final String TEAM_SQL = """
            WITH teams(id) AS (VALUES ('RED'), ('BLUE'), ('GREEN'))
            SELECT teams.id, COALESCE(sum((f.body->>'points')::double precision), 0) AS score
            FROM teams LEFT JOIN arena_read.fact f ON f.kind = 'points' AND f.body->>'teamId' = teams.id
            GROUP BY teams.id
            """;

    private static final String CAPTURES = """
            f.kind = 'capture' AND f.body->>'type' = 'HexCaptured'
            AND NOT EXISTS (
                SELECT 1 FROM arena_read.fact reverted
                WHERE reverted.kind = 'capture' AND reverted.aggregate_id = f.aggregate_id
                  AND reverted.body->>'type' = 'CaptureReverted'
                  AND reverted.body->>'captureId' = f.body->>'captureId'
            )
            """;

    private static final String PLAYER_SQL = """
            SELECT contributor.id, count(DISTINCT f.id)::double precision AS score
            FROM arena_read.fact f CROSS JOIN LATERAL
                 jsonb_array_elements_text(CASE WHEN f.body->>'type' = 'HexCaptured'
                      THEN f.body->'contributors' ELSE '[]'::jsonb END) AS contributor(id)
            WHERE
            """ + CAPTURES + " GROUP BY contributor.id";

    private final DatabaseClient db;
    private final ReactiveStringRedisTemplate redis;
    private final TransactionalOperator tx;

    Rankings(DatabaseClient db, ReactiveStringRedisTemplate redis, TransactionalOperator tx) {
        this.db = db;
        this.redis = redis;
        this.tx = tx;
    }

    Mono<List<Entry>> read(boolean teams, int limit) {
        return revision(false)
                .flatMap(revision -> redis.execute(READ, List.of(REVISION, teams ? TEAMS : PLAYERS),
                        List.of(revision.toString(), Integer.toString(limit))).next())
                .filter(result -> !result.isEmpty())
                .map(result -> IntStream.range(0, (result.size() - 1) / 2).mapToObj(i ->
                        new Entry(i + 1, result.get(i * 2 + 1).toString(),
                                Double.parseDouble(result.get(i * 2 + 2).toString()))).toList())
                .onErrorResume(error -> Mono.empty())
                .switchIfEmpty(Mono.defer(() -> recompute(teams, limit)));
    }

    Mono<List<Entry>> recompute(boolean teams, int limit) {
        return db.sql("SELECT * FROM (" + sql(teams) + ") scores ORDER BY score DESC, id COLLATE \"C\" DESC LIMIT :limit")
                .bind("limit", limit).map((row, metadata) -> new Score(row.get("id", String.class), row.get("score", Double.class)))
                .all().collectList().map(scores -> IntStream.range(0, scores.size())
                        .mapToObj(i -> new Entry(i + 1, scores.get(i).id(), scores.get(i).score())).toList());
    }

    @Scheduled(fixedDelayString = "${arena.ranking-refresh-ms:5000}")
    Mono<Void> refresh() {
        return Mono.defer(this::rebuild)
                .onErrorResume(error -> {
                    LoggerFactory.getLogger(Rankings.class).warn("Leaderboard cache rebuild failed", error);
                    return Mono.empty();
                });
    }

    Mono<Void> rebuild() {
        // Ranking writes increment this row in their own transaction. They wait here until the
        // Redis swap finishes. Their committed revisions then force fresh reads via PostgreSQL.
        return tx.transactional(revision(true).flatMap(version ->
                redis.opsForValue().get(REVISION).defaultIfEmpty("")
                        .filter(cached -> !cached.equals(version.toString()))
                        .flatMap(ignored -> replace(version)))).timeout(Duration.ofSeconds(12)).then();
    }

    private Mono<Long> replace(long version) {
        String suffix = ":tmp:" + UUID.randomUUID();
        String teamTemp = TEAMS + suffix;
        String playerTemp = PLAYERS + suffix;
        return stage(teamTemp, true).then(stage(playerTemp, false))
                .thenMany(redis.execute(REPLACE, List.of(teamTemp, playerTemp, TEAMS, PLAYERS, REVISION),
                        List.of(Long.toString(version)))).single()
                .filter(result -> result == 1).switchIfEmpty(Mono.error(new IllegalStateException("Temporary rankings expired")));
    }

    private Mono<Void> stage(String key, boolean teams) {
        var ops = redis.opsForZSet();
        return ops.add(key, MARKER, 0).then(redis.expire(key, Duration.ofMinutes(2)))
                .thenMany(scores(teams).buffer(500).concatMap(chunk -> {
                    Set<ZSetOperations.TypedTuple<String>> tuples = new java.util.HashSet<>();
                    chunk.forEach(score -> tuples.add(ZSetOperations.TypedTuple.of(score.id(), score.score())));
                    return ops.addAll(key, tuples);
                })).then();
    }

    private Flux<Score> scores(boolean teams) {
        return db.sql(sql(teams))
                .map((row, metadata) -> new Score(row.get("id", String.class), row.get("score", Double.class))).all();
    }

    private String sql(boolean teams) { return teams ? TEAM_SQL : PLAYER_SQL; }

    private Mono<Long> revision(boolean lock) {
        return db.sql("SELECT revision FROM arena_read.ranking_revision WHERE singleton" + (lock ? " FOR UPDATE" : ""))
                .map((row, metadata) -> row.get("revision", Long.class)).one();
    }
}
