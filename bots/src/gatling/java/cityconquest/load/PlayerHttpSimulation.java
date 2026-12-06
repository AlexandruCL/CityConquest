package cityconquest.load;

import static io.gatling.javaapi.core.CoreDsl.StringBody;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.jsonPath;
import static io.gatling.javaapi.core.CoreDsl.rampUsers;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

/**
 * The HTTP calls of 2,000 phones arriving (design §3.3 "join team, profile", §3.8, §3.15 "Bot swarm + Gatling for
 * HTTP"): each user joins a team on game-ledger ({@code POST /v1/players} with the dev token, 201, or 409 on a rerun),
 * reads its profile ({@code GET /v1/players/me}), then opens the map and the leaderboards on arena-query
 * ({@code GET /v1/hexes} over central Timișoara, {@code /v1/leaderboards/teams}, {@code /v1/leaderboards/players}).
 * Needs {@code AUTH=dev} (compose's default).
 *
 * <p>{@code -Dledger=URL} (default {@code $LEDGER_URL} or http://127.0.0.1:8081), {@code -Dquery=URL} (default
 * {@code $QUERY_URL} or http://127.0.0.1:8085), {@code -Dplayers=N} (default 2000), {@code -Dseconds=S} ramp (default
 * 60), {@code -Dprefix=P} player IDs {@code P_0001}... (default {@code gat}), {@code -Dp95=MS} (default 500),
 * {@code -Dp99=MS} (default 1000).
 */
public class PlayerHttpSimulation extends Simulation {
    static final String LEDGER = Settings.text("ledger", "LEDGER_URL", "http://127.0.0.1:8081");
    static final String QUERY = Settings.text("query", "QUERY_URL", "http://127.0.0.1:8085");
    static final int PLAYERS = Settings.number("players", "PLAYERS", 2000);
    static final int SECONDS = Settings.number("seconds", "SECONDS", 60);
    static final String PREFIX = Settings.text("prefix", "PREFIX", "gat");
    static final int P95_MS = Settings.number("p95", "P95_MS", 500);
    static final int P99_MS = Settings.number("p99", "P99_MS", 1000);
    static final String[] TEAMS = {"RED", "BLUE", "GREEN"};
    /** Central Timișoara, the console's default view (contracts/openapi/query.yaml example). */
    static final String BBOX = "21.19,45.72,21.27,45.79";

    static Iterator<Map<String, Object>> players() {
        AtomicInteger n = new AtomicInteger();
        return Stream.generate(() -> {
            int i = n.incrementAndGet();
            return Map.<String, Object>of("playerId", "%s_%04d".formatted(PREFIX, i), "team", TEAMS[(i - 1) % 3]);
        }).iterator();
    }

    HttpProtocolBuilder ledger = http.baseUrl(LEDGER).acceptHeader("application/json").contentTypeHeader("application/json");

    ScenarioBuilder arrive = scenario("a phone arrives").feed(players())
            .exec(http("POST /v1/players").post(LEDGER + "/v1/players")
                    .header("Authorization", "Bearer dev-#{playerId}")
                    .body(StringBody("{\"handle\":\"#{playerId}\",\"teamId\":\"#{team}\"}"))
                    .check(status().in(201, 409)))
            .exec(http("GET /v1/players/me").get(LEDGER + "/v1/players/me")
                    .header("Authorization", "Bearer dev-#{playerId}")
                    .check(status().is(200), jsonPath("$.teamId").exists()))
            .exec(http("GET /v1/hexes").get(QUERY + "/v1/hexes?bbox=" + BBOX).check(status().is(200)))
            .exec(http("GET /v1/leaderboards/teams").get(QUERY + "/v1/leaderboards/teams").check(status().is(200)))
            .exec(http("GET /v1/leaderboards/players").get(QUERY + "/v1/leaderboards/players?limit=25").check(status().is(200)));

    {
        setUp(arrive.injectOpen(rampUsers(PLAYERS).during(SECONDS)))
                .protocols(ledger)
                .assertions(
                        global().failedRequests().percent().is(0.0),
                        global().responseTime().percentile(95.0).lt(P95_MS),
                        global().responseTime().percentile(99.0).lt(P99_MS));
    }
}
