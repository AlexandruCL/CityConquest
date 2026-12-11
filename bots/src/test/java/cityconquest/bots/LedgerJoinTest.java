package cityconquest.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Random;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

class LedgerJoinTest {

    /** A stand-in for game-ledger's POST /v1/players: 201 the first time, 409 after. */
    static HttpServer ledger(List<String> requests) throws Exception {
        Set<String> joined = ConcurrentHashMap.newKeySet();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/players", ex -> {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(ex.getRequestMethod() + " " + auth + " " + ex.getRequestHeaders().getFirst("Content-Type") + " " + body);
            int status = joined.add(auth) ? 201 : 409;
            ex.sendResponseHeaders(status, -1);
            ex.close();
        });
        server.start();
        return server;
    }

    @Test
    void joinsWithTheDevTokenAndTreatsAConflictAsAlreadyJoined() throws Exception {
        List<String> requests = new CopyOnWriteArrayList<>();
        HttpServer server = ledger(requests);
        try {
            LedgerJoin join = new LedgerJoin(URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
            assertThat(join.join("bot_0001", "RED")).isEqualTo(LedgerJoin.Result.JOINED);
            assertThat(join.join("bot_0001", "RED")).isEqualTo(LedgerJoin.Result.ALREADY);
            assertThat(requests.getFirst())
                    .isEqualTo("POST Bearer dev-bot_0001 application/json {\"handle\":\"bot_0001\",\"teamId\":\"RED\"}");
        } finally {
            server.stop(0);
        }
        assertThat(new LedgerJoin(URI.create("http://127.0.0.1:1")).join("bot_0001", "RED"))
                .isEqualTo(LedgerJoin.Result.FAILED);
    }

    @Test
    void theSwarmJoinsEveryBotBeforeItMoves() throws Exception {
        List<String> requests = new CopyOnWriteArrayList<>();
        HttpServer ledger = ledger(requests);
        try (TinyPlayServer play = new TinyPlayServer()) {
            SwarmOptions options = SwarmOptions.parse(new String[] {"--bots", "3", "--team", "all", "--duration-s", "1",
                    "--interval-ms", "200", "--ws-url", "ws://127.0.0.1:" + play.port() + "/play",
                    "--ledger-url", "http://127.0.0.1:" + ledger.getAddress().getPort()}, Map.of());
            SwarmStats stats = new BotSwarm(options).run();
            assertThat(stats.joined.get()).isEqualTo(3);
            assertThat(stats.joinFailures.get()).isZero();
            assertThat(requests).anySatisfy(r -> assertThat(r).contains("dev-bot_0002").contains("\"teamId\":\"BLUE\""));
        } finally {
            ledger.stop(0);
        }
    }

    /** W1's bulkhead: a join that waited 4 s gets 503 with Retry-After: 1. The bot waits and tries again. */
    @Test
    void aBusyLedgerIsTriedAgainAfterItsRetryAfter() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/players", ex -> {
            ex.getRequestBody().readAllBytes();
            int n = calls.incrementAndGet();
            if (n <= 2) ex.getResponseHeaders().set("Retry-After", n == 1 ? "1" : "4");
            ex.sendResponseHeaders(n <= 2 ? 503 : 201, -1);
            ex.close();
        });
        server.start();
        try {
            List<Duration> waits = new CopyOnWriteArrayList<>();
            AtomicLong retries = new AtomicLong();
            Clock clock = Clock.fixed(Instant.parse("2026-12-11T10:00:00Z"), ZoneOffset.UTC);
            LedgerJoin join = new LedgerJoin(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), retries,
                    waits::add, clock);
            assertThat(join.join("bot_0001", "RED", clock.instant().plusSeconds(60), new Random(1)))
                    .isEqualTo(LedgerJoin.Result.JOINED);
            assertThat(calls.get()).isEqualTo(3);
            assertThat(retries.get()).isEqualTo(2);
            // the policy's uniform(1, 2) s first, then at least the 4 s the ledger asked for
            assertThat(waits.get(0)).isBetween(Duration.ofSeconds(1), Duration.ofSeconds(2));
            assertThat(waits.get(1)).isGreaterThanOrEqualTo(Duration.ofSeconds(4));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aLedgerThatIsAwayIsTriedUntilTheBotGivesUp() {
        List<Duration> waits = new CopyOnWriteArrayList<>();
        AtomicLong retries = new AtomicLong();
        Instant[] now = {Instant.parse("2026-12-11T10:00:00Z")};
        Clock clock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now[0]; }
        };
        LedgerJoin join = new LedgerJoin(URI.create("http://127.0.0.1:1"), retries, d -> {
            waits.add(d);
            now[0] = now[0].plus(d);
        }, clock);
        assertThat(join.join("bot_0001", "RED", now[0].plusSeconds(30), new Random(2)))
                .isEqualTo(LedgerJoin.Result.FAILED);
        assertThat(retries.get()).isEqualTo(waits.size()).isGreaterThanOrEqualTo(5);
        assertThat(waits.stream().mapToLong(Duration::toMillis).sum()).isLessThan(30_000);
    }

    @Test
    void aRefusedJoinIsNotTriedAgain() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/players", ex -> {
            ex.getRequestBody().readAllBytes();
            calls.incrementAndGet();
            ex.sendResponseHeaders(400, -1);
            ex.close();
        });
        server.start();
        try {
            AtomicLong retries = new AtomicLong();
            LedgerJoin join = new LedgerJoin(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), retries,
                    d -> {}, Clock.systemUTC());
            assertThat(join.join("bot_0001", "RED", Instant.now().plusSeconds(60), new Random(3)))
                    .isEqualTo(LedgerJoin.Result.FAILED);
            assertThat(calls.get()).isEqualTo(1);
            assertThat(retries.get()).isZero();
        } finally {
            server.stop(0);
        }
    }
}
