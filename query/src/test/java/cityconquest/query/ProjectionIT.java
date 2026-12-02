package cityconquest.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.file.Path;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.uber.h3core.H3Core;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.redpanda.RedpandaContainer;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "arena.auth=dev", "arena.ranking-refresh-ms=60000"})
@Testcontainers
class ProjectionIT {
    private static final Duration WAIT = Duration.ofSeconds(25);
    private static final String CELL = "891ec2a1d23ffff";
    private static final LocalDate DAY = LocalDate.now(ZoneOffset.UTC);
    private static final String[] TOPICS = {"game.events.v1", "hex.owners.v1", "hex.progress.v1",
            "presence.pings.v1", "fairplay.signals.v1", "proposal.events.v1", "hex.owners.v1.cc-query.dlt"};

    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");
    @Container static final RedpandaContainer KAFKA = new RedpandaContainer("redpandadata/redpanda:v26.2.7");
    @Container static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @BeforeAll static void topics() throws Exception {
        try (var admin = AdminClient.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(Arrays.stream(TOPICS).map(topic -> new NewTopic(topic, 3, (short) 1)).toList())
                    .all().get(20, TimeUnit.SECONDS);
        }
    }

    @DynamicPropertySource static void properties(DynamicPropertyRegistry properties) {
        properties.add("READDB_URL", () -> "r2dbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getFirstMappedPort() + "/" + POSTGRES.getDatabaseName());
        properties.add("READDB_USER", POSTGRES::getUsername);
        properties.add("READDB_PASSWORD", POSTGRES::getPassword);
        properties.add("KAFKA_BOOTSTRAP", KAFKA::getBootstrapServers);
        properties.add("REDIS_URL", () -> "redis://" + REDIS.getHost() + ":" + REDIS.getFirstMappedPort());
    }

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired ProjectionStore projections;
    @Autowired Rankings rankings;
    @Autowired H3Core h3;
    @Autowired JsonMapper json;
    @Autowired ReactiveStringRedisTemplate redis;
    @Autowired DatabaseClient db;
    @LocalServerPort int port;

    @Test
    void authenticatedHttpStreamSendsAnImmediateRefreshOnEachConnection() throws Exception {
        var http = HttpClient.newHttpClient();
        var uri = URI.create("http://localhost:" + port + "/v1/stream/console");
        var unauthorized = http.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.discarding());
        assertThat(unauthorized.statusCode()).isEqualTo(401);
        for (int i = 0; i < 2; i++) {
            var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5))
                    .header("Accept", "text/event-stream").header("Authorization", "Bearer dev-moderator").GET().build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            assertThat(response.statusCode()).isEqualTo(200);
            try (var lines = new BufferedReader(new InputStreamReader(response.body()))) {
                assertThat(lines.readLine()).isEqualTo("event:refresh");
                assertThat(lines.readLine()).isEqualTo("data:{}");
            }
        }
    }

    @Test
    void kafkaReplayFencesOwnershipAndServesCaptureAndModerationProjections() throws Exception {
        var captured = json.readTree(Path.of("..", "contracts", "fixtures", "game.events.v1",
                "861ec2a17ffffff__hex-captured.json").toFile());
        var captureBody = (tools.jackson.databind.node.ObjectNode) captured;
        captureBody.put("ledgerTs", Instant.now().toString());
        send("game.events.v1", "861ec2a17ffffff", captured.toString());
        send("game.events.v1", "861ec2a17ffffff", captureBody.put("eventId", "different-event-id").toString());
        send("hex.owners.v1", CELL, owner(2, "BLUE"));
        send("hex.owners.v1", CELL, owner(2, "RED"));
        send("hex.owners.v1", CELL, owner(1, "RED"));
        send("hex.progress.v1", "861ec2a17ffffff", """
                {"h3":"891ec2a1d23ffff","version":1,"ownerVersion":2,"contested":true,
                "progress":{"RED":40,"BLUE":0,"GREEN":0}}
                """);
        send("hex.owners.v1", CELL, "{invalid");
        send("fairplay.signals.v1", "pl_0417", """
                {"playerId":"pl_0417","caseId":"case_a","modelScore":0.9,"day":"%s",
                "aggregateVersion":2,"featureSummary":"Mock flag","ruleHits":["MOCK_FLAG"],"evidenceIds":["pos_a"],
                "hexes":["891ec2a1d23ffff","861ec2a17ffffff","nope"]}
                """.formatted(DAY));
        send("fairplay.signals.v1", "pl_0417", """
                {"playerId":"pl_0417","caseId":"case_a","modelScore":0.3,"day":"%s",
                "aggregateVersion":1,"ruleHits":[],"evidenceIds":[]}
                """.formatted(DAY));
        send("proposal.events.v1", "prop_a", """
                {"type":"ProposalApplied","proposalId":"prop_a","aggregateVersion":3,"outcome":"Warning issued"}
                """);
        send("proposal.events.v1", "prop_a", """
                {"type":"ProposalCreated","proposalId":"prop_a","aggregateVersion":1,"rationale":"Evidence verified"}
                """);
        send("presence.pings.v1", "pl_0417", """
                {"playerId":"pl_0417","deviceSeq":2,"sessionId":"a","h3":"891ec2a1d23ffff","speedKmh":6,"accuracyM":9}
                """);

        var center = h3.cellToLatLng(CELL);
        String bbox = (center.lng - 0.01) + "," + (center.lat - 0.01) + "," + (center.lng + 0.01) + "," + (center.lat + 0.01);
        await().atMost(WAIT).untilAsserted(() -> {
            var hex = get("/v1/hexes?bbox={bbox}&res=9", bbox).path(0);
            assertThat(hex.path("ownerVersion").asLong()).isEqualTo(2);
            assertThat(hex.path("ownerTeam").asText()).isEqualTo("BLUE");
            assertThat(hex.path("progress").path("RED").asInt()).isEqualTo(40);
            assertThat(get("/v1/hexes/" + CELL + "/history").size()).isEqualTo(1);
            assertThat(get("/v1/leaderboards/players").findValuesAsString("id")).contains("pl_0417", "pl_1102");
            assertThat(get("/v1/cases?day={day}&minScore=0.8", DAY).findValuesAsString("caseId")).containsExactly("case_a");
            assertThat(get("/v1/cases/case_a").path("evidenceIds").get(0).asText()).isEqualTo("pos_a");
            // Only res-9 cells are kept: the res-6 cell and the malformed one are dropped, the case stays.
            assertThat(get("/v1/cases/case_a").path("hexes").valueStream().map(JsonNode::asText)).containsExactly("891ec2a1d23ffff");
            assertThat(get("/v1/proposals?status=APPLIED").get(0).path("rationale").asText()).isEqualTo("Evidence verified");
            assertThat(get("/v1/dlq").findValuesAsString("topic")).contains("hex.owners.v1.cc-query.dlt");
            assertThat(get("/v1/players/pl_0417/movement?days=1").path("days").get(0).path("positions").asInt()).isEqualTo(1);
            assertThat(get("/v1/stats/dominance?from={day}&to={day}", DAY, DAY).get(0).path("captures").asInt()).isEqualTo(1);
        });

        db.sql("INSERT INTO arena_read.detector_label VALUES (:day,'pl_0417',true),(:day,'pl_other',true)")
                .bind("day", DAY).then().block(WAIT);
        var quality = get("/v1/detector/quality?from={day}&to={day}", DAY, DAY);
        assertThat(quality.path("precision").asDouble()).isEqualTo(1);
        assertThat(quality.path("recall").asDouble()).isEqualTo(0.5);
        assertThat(redis.opsForHash().get("cc:query:hex:" + CELL, "ownerTeam").block(WAIT)).isEqualTo("\"BLUE\"");
    }

    @Test
    void h10RebuildAndConcurrentCommitsAgreeWithFullRecomputation() {
        var writes = Flux.range(1, 80).flatMap(version ->
                projections.apply(ArenaEvent.read(new ConsumerRecord<>("game.events.v1", 0, version, "match", """
                        {"type":"TeamPointsAwarded","eventId":"points-%d","aggregateId":"match",
                         "aggregateVersion":%d,"teamId":"%s","points":1}
                        """.formatted(version, version, version % 2 == 0 ? "BLUE" : "GREEN")), json, h3)), 8);
        var rebuilds = Flux.range(1, 10).concatMap(ignored -> rankings.rebuild().thenReturn(true));
        Flux.merge(writes, rebuilds).then().block(WAIT);

        var full = rankings.recompute(true, 3).block(WAIT);
        assertThat(full).containsExactly(new Rankings.Entry(1, "GREEN", 40), new Rankings.Entry(2, "BLUE", 40),
                new Rankings.Entry(3, "RED", 0));
        assertThat(rankings.read(true, 3).block(WAIT)).isEqualTo(full);
        rankings.rebuild().block(WAIT);
        assertThat(rankings.read(true, 3).block(WAIT)).isEqualTo(full);
        assertThat(redis.opsForZSet().score("cc:{rankings}:teams", "GREEN").block(WAIT)).isEqualTo(40);
        assertThat(rankings.read(false, 50).block(WAIT)).isEqualTo(rankings.recompute(false, 50).block(WAIT));
    }

    private String owner(long version, String team) {
        return """
            {"h3":"%s","ownerTeam":"%s","ownerVersion":%d,"weight":1,"masked":false}
            """.formatted(CELL, team, version);
    }

    private JsonNode get(String uri, Object... args) {
        return RestClient.create("http://localhost:" + port).get().uri(uri, args)
                .header("Authorization", "Bearer dev-moderator").retrieve().body(JsonNode.class);
    }

    private void send(String topic, String key, String body) throws Exception {
        kafka.send(topic, key, body).get(10, TimeUnit.SECONDS);
    }
}
