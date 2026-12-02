package cityconquest.ledger.hex;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Duration;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import cityconquest.ledger.support.Fixtures;
import cityconquest.ledger.support.Http;
import cityconquest.ledger.support.LedgerIntegrationTest;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** ResyncHex over Kafka and GET /internal/hexes/{h3}. No player is touched, so the fixture players stay as they are. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class HexReadIT extends LedgerIntegrationTest {
    private static final String H3 = "891ec2a1d23ffff";
    private static final String REGION = "861ec2a17ffffff";
    private static final String OTHER_H3 = "891ec2a1d27ffff"; // same region, never in the hex table here
    private static final Duration WAIT = Duration.ofSeconds(30);

    @Value("${local.server.port}") int port;
    @Autowired KafkaTemplate<String, String> kafka;

    private void send(JsonNode command) throws Exception {
        kafka.send("game.commands.v1", REGION, command.toString()).get();
    }

    private ObjectNode resync(String commandId, String h3) {
        ObjectNode c = (ObjectNode) Fixtures.read("resync-hex").deepCopy();
        c.put("commandId", commandId).put("h3", h3);
        return c;
    }

    private void seedHex() {
        jdbc.sql("INSERT INTO hex (h3, owner_team, owner_version, weight, masked) VALUES (:h, 'BLUE', 4, 2, false)")
                .param("h", H3).update();
    }

    /** One partition is FIFO: once the sentinel (an unknown hex, so it writes only processed_command) is seen, the earlier commands are done. */
    private void sendSentinelAndWait() throws Exception {
        send(resync("resync-sentinel", OTHER_H3));
        await(WAIT, "sentinel resync", () -> count("processed_command WHERE command_id = 'resync-sentinel'") == 1);
    }

    private HttpResponse<String> get(String path, String authorization) throws Exception {
        return new Http(port).call("GET", path, authorization, null);
    }

    @Test
    void resyncRewritesTheCurrentHexOwner() throws Exception {
        seedHex();
        send(Fixtures.read("resync-hex"));
        await(WAIT, "HexOwner row", () -> count("domain_event WHERE type = 'HexOwner'") == 1);

        assertThat(outbox("HexOwner")).containsExactly(json.readTree("""
                {"h3": "891ec2a1d23ffff", "ownerTeam": "BLUE", "ownerVersion": 4, "weight": 2, "masked": false}"""));
        assertThat(count("domain_event")).isEqualTo(1);
        assertThat(jdbc.sql("SELECT aggregate_version FROM domain_event").query(Long.class).single()).isEqualTo(4);
        assertThat(jdbc.sql("SELECT key FROM domain_event").query(String.class).single()).isEqualTo(H3);
        // no bump: the row is as it was
        assertThat(jdbc.sql("SELECT owner_version FROM hex WHERE h3 = :h").param("h", H3).query(Long.class).single()).isEqualTo(4);
        assertThat(count("processed_command WHERE command_id = 'resync-891ec2a1d23ffff-0193c8'")).isEqualTo(1);
    }

    @Test
    void duplicateResyncIsIgnored() throws Exception {
        seedHex();
        send(Fixtures.read("resync-hex"));
        send(Fixtures.read("resync-hex"));
        sendSentinelAndWait();

        assertThat(outbox("HexOwner")).hasSize(1);
        assertThat(count("domain_event")).isEqualTo(1);
    }

    @Test
    void resyncOfUnknownHexWritesNothing() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(HexService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            send(Fixtures.read("resync-hex")); // no hex row at all
            await(WAIT, "resync processed", () -> count("processed_command") == 1);

            assertThat(count("hex")).isZero();
            assertThat(count("domain_event")).isZero();
            assertThat(appender.list).filteredOn(e -> e.getLevel() == Level.INFO)
                    .hasSize(1)
                    .allSatisfy(e -> assertThat(e.getFormattedMessage()).contains(H3));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void internalHexReturnsItsState() throws Exception {
        seedHex();
        HttpResponse<String> r = get("/internal/hexes/" + H3, "Bearer dev-zone-engine");

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(json.readTree(r.body())).isEqualTo(json.readTree("""
                {"h3": "891ec2a1d23ffff", "ownerTeam": "BLUE", "ownerVersion": 4, "weight": 2, "masked": false}"""));
    }

    @Test
    void internalUnknownHexReturnsDefaults() throws Exception {
        HttpResponse<String> r = get("/internal/hexes/" + H3, "Bearer dev-zone-engine");

        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(r.body());
        assertThat(body.has("ownerTeam")).isTrue();
        assertThat(body.get("ownerTeam").isNull()).isTrue();
        assertThat(body).isEqualTo(json.readTree("""
                {"h3": "891ec2a1d23ffff", "ownerTeam": null, "ownerVersion": 0, "weight": 1, "masked": false}"""));
        assertThat(count("hex")).isZero(); // a read creates no row
    }

    @Test
    void internalMalformedH3Returns400() throws Exception {
        // 14 and 16 digits, upper case, a non-hex letter
        for (String bad : new String[] {"891ec2a1d23fff", "891ec2a1d23ffffe", "891EC2A1D23FFFF", "891ec2a1d23ffgf"}) {
            HttpResponse<String> r = get("/internal/hexes/" + bad, "Bearer dev-zone-engine");
            assertThat(r.statusCode()).as(bad).isEqualTo(400);
            assertThat(r.headers().firstValue("Content-Type").orElse("")).as(bad).startsWith("application/problem+json");
            assertThat(json.readTree(r.body()).path("status").asInt()).as(bad).isEqualTo(400);
        }
    }

    @Test
    void internalHexNeedsAToken() throws Exception {
        HttpResponse<String> r = get("/internal/hexes/" + H3, null);

        assertThat(r.statusCode()).isEqualTo(401);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
    }
}
