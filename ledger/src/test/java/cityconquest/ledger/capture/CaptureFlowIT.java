package cityconquest.ledger.capture;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import cityconquest.ledger.support.Fixtures;
import cityconquest.ledger.support.LedgerIntegrationTest;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class CaptureFlowIT extends LedgerIntegrationTest {
    private static final String H3 = "891ec2a1d23ffff";
    private static final String REGION = "861ec2a17ffffff";
    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired CaptureService service;

    private void send(JsonNode command) throws Exception {
        kafka.send("game.commands.v1", REGION, command.toString()).get();
    }

    private ObjectNode command(String fixture, String commandId, String h3, String toTeam, String fromTeam, long seen) {
        ObjectNode c = (ObjectNode) Fixtures.read(fixture).deepCopy();
        c.put("commandId", commandId).put("h3", h3).put("toTeam", toTeam).put("fromTeam", fromTeam).put("seenOwnerVersion", seen);
        return c;
    }

    /** A capture of another hex in the same region: the partition is FIFO, so once it is applied everything sent before it is done. */
    private void sendSentinelAndWait() throws Exception {
        send(command("capture-completed-first", "cap-sentinel", "891ec2a1d27ffff", "RED", null, 0));
        await(WAIT, "sentinel capture", () -> count("capture WHERE id = 'cap-sentinel'") == 1);
    }

    private String ownerTeam() {
        return jdbc.sql("SELECT owner_team FROM hex WHERE h3 = :h").param("h", H3).query(String.class).single();
    }

    private long ownerVersion() {
        return jdbc.sql("SELECT owner_version FROM hex WHERE h3 = :h").param("h", H3).query(Long.class).single();
    }

    private static ObjectNode without(JsonNode event, String... fields) {
        ObjectNode copy = (ObjectNode) event.deepCopy();
        copy.remove(List.of(fields));
        return copy;
    }

    @Test
    void firstCaptureCreatesHexAndWritesHexCapturedAndHexOwner() throws Exception {
        send(Fixtures.read("capture-completed-first"));
        await(WAIT, "HexOwner row", () -> count("domain_event WHERE type = 'HexOwner'") == 1);

        assertThat(ownerTeam()).isEqualTo("BLUE");
        assertThat(ownerVersion()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT status FROM capture").query(String.class).list()).containsExactly("ACCEPTED");
        assertThat(without(outbox("HexCaptured").getFirst(), "eventId", "ledgerTs"))
                .isEqualTo(without(Fixtures.read("hex-captured"), "eventId", "ledgerTs"));
        assertThat(outbox("HexOwner")).containsExactly(Fixtures.read("hex-owner"));
        assertThat(count("domain_event")).isEqualTo(2);
    }

    @Test
    void duplicateCommandIsIgnored() throws Exception {
        send(Fixtures.read("capture-completed-first"));
        send(Fixtures.read("capture-completed-first"));
        sendSentinelAndWait();

        assertThat(count("capture WHERE h3 = '" + H3 + "'")).isEqualTo(1);
        assertThat(ownerVersion()).isEqualTo(1);
        assertThat(count("domain_event WHERE aggregate_id = '" + H3 + "'")).isEqualTo(2);
    }

    @Test
    void staleVersionIsRejected() throws Exception {
        send(Fixtures.read("capture-completed-first"));
        send(Fixtures.read("capture-completed-stale"));
        await(WAIT, "CaptureRejected row", () -> count("domain_event WHERE type = 'CaptureRejected'") == 1);

        assertThat(count("capture")).isEqualTo(1);
        assertThat(ownerTeam()).isEqualTo("BLUE");
        assertThat(without(outbox("CaptureRejected").getFirst(), "eventId", "ledgerTs"))
                .isEqualTo(without(Fixtures.read("capture-rejected"), "eventId", "ledgerTs"));
        assertThat(outbox("CaptureRejected").getFirst().path("reason").asString()).isEqualTo("STALE");
        assertThat(outbox("CaptureRejected").getFirst().path("currentOwnerVersion").asLong()).isEqualTo(1);
    }

    @Test
    void secondCaptureWithSeenVersionOneFlipsOwner() throws Exception {
        send(Fixtures.read("capture-completed-first"));
        send(command("capture-completed-first", "cap-891ec2a1d23ffff-000003", H3, "RED", "BLUE", 1));
        await(WAIT, "second capture", () -> count("capture") == 2);

        assertThat(ownerVersion()).isEqualTo(2);
        assertThat(ownerTeam()).isEqualTo("RED");
        assertThat(jdbc.sql("SELECT from_team FROM capture WHERE version = 2").query(String.class).single()).isEqualTo("BLUE");
    }

    @Test
    void concurrentCapturesOfOneVersionAcceptExactlyOne() throws Exception {
        var a = new CaptureCommandBuilder("cap-race-a", "BLUE");
        var b = new CaptureCommandBuilder("cap-race-b", "RED");
        var barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Object>> runs = pool.invokeAll(List.of(a, b).stream().<java.util.concurrent.Callable<Object>>map(c -> () -> {
                barrier.await();
                service.capture(c.build());
                return null;
            }).toList());
            for (Future<Object> f : runs) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(jdbc.sql("SELECT status FROM capture").query(String.class).list()).containsExactly("ACCEPTED");
        assertThat(count("domain_event WHERE type = 'CaptureRejected'")).isEqualTo(1);
        assertThat(ownerVersion()).isEqualTo(1);
    }

    /** Same hex, same seen version 0, different command id and team. */
    private record CaptureCommandBuilder(String id, String team) {
        CaptureCommand build() {
            return new CaptureCommand(id, H3, REGION, team, null, 0L,
                    List.of(new CaptureCommand.Contributor("pl_0417", 0)), "2026-12-09T18:03:30.004Z");
        }
    }

    @Test
    void malformedMessageGoesToDltAndConsumptionContinues() throws Exception {
        String garbage = "this is not json " + UUID.randomUUID();
        kafka.send("game.commands.v1", REGION, garbage).get();
        send(Fixtures.read("capture-completed-first"));

        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "dlt-test-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        boolean seen = false;
        try (var consumer = new KafkaConsumer<String, String>(p)) {
            consumer.subscribe(List.of("game.commands.v1.cc-ledger.dlt"));
            long end = System.nanoTime() + Duration.ofSeconds(40).toNanos(); // retries wait 1 + 2 + 4 s first
            while (!seen && System.nanoTime() < end) {
                for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofMillis(500))) {
                    seen |= garbage.equals(r.value());
                }
            }
        }
        assertThat(seen).as("garbage message on the DLT").isTrue();

        await(WAIT, "valid command applied", () -> count("capture") == 1);
        assertThat(ownerTeam()).isEqualTo("BLUE");
    }
}
