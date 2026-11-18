package cityconquest.query;

import java.time.Duration;
import java.util.List;

import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
class HexCache {
    private static final RedisScript<Long> WRITE = RedisScript.of("""
            local old = redis.call('HGET', KEYS[1], ARGV[1] .. ':version')
            local version = ARGV[2]
            if old and (#old > #version or (#old == #version and old > version)) then return 0 end
            local body = cjson.decode(ARGV[3])
            redis.call('HSET', KEYS[1], ARGV[1] .. ':version', version)
            if ARGV[1] == 'owner' then
              redis.call('HSET', KEYS[1], 'ownerTeam', cjson.encode(body.ownerTeam),
                         'ownerVersion', version, 'weight', body.weight, 'masked', tostring(body.masked))
            else
              redis.call('HSET', KEYS[1], 'progress', cjson.encode(body.progress),
                         'contested', tostring(body.contested), 'progressAt', ARGV[4],
                         'progressOwnerVersion', cjson.encode(body.ownerVersion or cjson.null))
            end
            redis.call('EXPIRE', KEYS[1], 86400)
            return 1
            """, Long.class);

    private final DatabaseClient db;
    private final ReactiveStringRedisTemplate redis;

    HexCache(DatabaseClient db, ReactiveStringRedisTemplate redis) {
        this.db = db;
        this.redis = redis;
    }

    Mono<Void> refresh(String kind, String h3) {
        return db.sql("""
                SELECT version, body::text AS body, occurred_at::text AS occurred FROM arena_read.latest
                WHERE kind = :kind AND aggregate_id = :h3
                """).bind("kind", kind).bind("h3", h3)
                .map((row, metadata) -> List.of(kind, row.get("version").toString(), row.get("body", String.class),
                        row.get("occurred", String.class)))
                .one().flatMap(args -> write(h3, args)).timeout(Duration.ofSeconds(2))
                .onErrorResume(error -> {
                    LoggerFactory.getLogger(HexCache.class).debug("Hex cache refresh failed for {}", h3, error);
                    return Mono.empty();
                });
    }

    @Scheduled(initialDelay = 5000, fixedDelay = 300_000)
    Mono<Void> reconcile() {
        return db.sql("""
                SELECT aggregate_id, kind, version, body::text AS body, occurred_at::text AS occurred
                FROM arena_read.latest
                WHERE kind = 'owner' OR (kind = 'progress' AND occurred_at >= now() - interval '1 hour')
                """).filter(statement -> statement.fetchSize(256))
                .map((row, metadata) -> new CacheEntry(row.get("aggregate_id", String.class),
                        List.of(row.get("kind", String.class), row.get("version").toString(), row.get("body", String.class),
                                row.get("occurred", String.class))))
                .all().flatMap(entry -> write(entry.cell(), entry.args()).timeout(Duration.ofSeconds(2)), 8)
                .then().onErrorResume(error -> {
                    LoggerFactory.getLogger(HexCache.class).warn("Hex cache reconciliation failed", error);
                    return Mono.empty();
                });
    }

    private Mono<Void> write(String cell, List<String> args) {
        return redis.execute(WRITE, List.of("cc:query:hex:" + cell), args).then();
    }

    private record CacheEntry(String cell, List<String> args) {}
}
