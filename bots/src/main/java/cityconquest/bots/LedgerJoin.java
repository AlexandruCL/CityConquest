package cityconquest.bots;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Joins a bot to its team through the ledger, as the design's bot swarm does (§3.3: "join team, profile"):
 * {@code POST /v1/players} with the dev token {@code Bearer dev-<playerId>} (contracts/keycloak-roles.md). The ledger
 * then knows the player's team; once it emits PlayerJoined, the engine takes the team from there.
 *
 * <p>A join that the ledger cannot take now is tried again until {@code giveUpAt}: a 503 (the ledger's bulkhead, with
 * {@code Retry-After}), a 429, a 500/502/504, a timeout or a failed connection. The wait is the {@link Reconnect}
 * policy's, uniform(1, min(30, 2 + n/2)) s, and at least {@code Retry-After}. Any other answer is final.
 */
public final class LedgerJoin {
    public enum Result { JOINED, ALREADY, FAILED }

    /** Sleeps; a test replaces it. */
    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration d) throws InterruptedException;
    }

    private final URI players;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final AtomicLong retries;
    private final Sleeper sleeper;
    private final Clock clock;

    public LedgerJoin(URI ledger) {
        this(ledger, new AtomicLong(), Thread::sleep, Clock.systemUTC());
    }

    /** @param retries counts every join tried again */
    public LedgerJoin(URI ledger, AtomicLong retries) {
        this(ledger, retries, Thread::sleep, Clock.systemUTC());
    }

    LedgerJoin(URI ledger, AtomicLong retries, Sleeper sleeper, Clock clock) {
        this.players = ledger.resolve("/v1/players");
        this.retries = retries;
        this.sleeper = sleeper;
        this.clock = clock;
    }

    /** One try, no retries. */
    public Result join(String playerId, String team) {
        return join(playerId, team, Instant.MIN, new Random(0));
    }

    /** Tries until the ledger answers for good or {@code giveUpAt} has passed. */
    public Result join(String playerId, String team, Instant giveUpAt, Random random) {
        Reconnect policy = new Reconnect(random);
        while (true) {
            Attempt a = attempt(playerId, team);
            if (a.result() != null) return a.result();
            Duration wait = policy.next();
            if (a.retryAfter().compareTo(wait) > 0) wait = a.retryAfter();
            if (!clock.instant().plus(wait).isBefore(giveUpAt)) return Result.FAILED;
            retries.incrementAndGet();
            try {
                sleeper.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Result.FAILED;
            }
        }
    }

    /** A final result, or null with the wait the ledger asked for. */
    private record Attempt(Result result, Duration retryAfter) {
        static Attempt done(Result r) {
            return new Attempt(r, Duration.ZERO);
        }
    }

    private Attempt attempt(String playerId, String team) {
        String body = "{\"handle\":\"" + playerId + "\",\"teamId\":\"" + team + "\"}";
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(players)
                    .timeout(Duration.ofSeconds(5))
                    .header("Authorization", "Bearer dev-" + playerId)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            return switch (r.statusCode()) {
                case 201 -> Attempt.done(Result.JOINED);
                case 409 -> Attempt.done(Result.ALREADY); // joined on an earlier run, or an earlier try got through
                case 429, 500, 502, 503, 504 -> new Attempt(null, retryAfter(r));
                default -> Attempt.done(Result.FAILED);
            };
        } catch (IOException e) { // timeout, refused or dropped connection
            return new Attempt(null, Duration.ZERO);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Attempt.done(Result.FAILED);
        } catch (RuntimeException e) {
            return Attempt.done(Result.FAILED);
        }
    }

    /** {@code Retry-After} in seconds; zero when absent or not a number. */
    static Duration retryAfter(HttpResponse<?> r) {
        return r.headers().firstValue("Retry-After").map(v -> {
            try {
                return Duration.ofSeconds(Math.max(0, Long.parseLong(v.trim())));
            } catch (NumberFormatException e) {
                return Duration.ZERO;
            }
        }).orElse(Duration.ZERO);
    }
}
