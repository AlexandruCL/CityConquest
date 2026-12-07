package cityconquest.load;

import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.jsonPath;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

/**
 * zone-engine's HTTP API under load (design §3.8, §3.15 "Bot swarm + Gatling for HTTP"): what the console and a
 * dashboard poll while the bots play. Each user reads {@code /v1/stats}, the hot hex's {@code /live} and
 * {@code /health} once. Run it while bots load the engine, so the HTTP threads compete with the hex actors.
 *
 * <p>{@code -Dengine=URL} (default {@code $ENGINE_URL} or http://127.0.0.1:8083), {@code -Dhex=H3} (default the
 * Piața Victoriei cell, the design's hot hex), {@code -Drate=N} users a second (default 200), {@code -Dseconds=S}
 * (default 60), {@code -Dp99=MS} the p99 to hold (default 100).
 */
public class EngineHttpSimulation extends Simulation {
    static final String ENGINE = Settings.text("engine", "ENGINE_URL", "http://127.0.0.1:8083");
    static final String HOT_HEX = Settings.text("hex", "HOT_HEX", "891e1928ecfffff");
    static final int RATE = Settings.number("rate", "RATE", 200);
    static final int SECONDS = Settings.number("seconds", "SECONDS", 60);
    static final int P99_MS = Settings.number("p99", "P99_MS", 100);

    HttpProtocolBuilder protocol = http.baseUrl(ENGINE).acceptHeader("application/json").shareConnections();

    ScenarioBuilder poll = scenario("engine dashboard poll").exec(
            http("GET /v1/stats").get("/v1/stats")
                    .check(status().is(200), jsonPath("$.tickP99Ms").exists(), jsonPath("$.activeHexes").exists()),
            http("GET /v1/hexes/{h3}/live").get("/v1/hexes/" + HOT_HEX + "/live").check(status().in(200, 404)),
            http("GET /health").get("/health").check(status().is(200), jsonPath("$.status").is("UP")));

    {
        setUp(poll.injectOpen(constantUsersPerSec(RATE).during(SECONDS)))
                .protocols(protocol)
                .assertions(
                        global().failedRequests().percent().is(0.0),
                        global().responseTime().percentile(99.0).lt(P99_MS));
    }
}
