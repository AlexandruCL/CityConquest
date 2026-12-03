package cityconquest.ledger.points;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import cityconquest.ledger.support.LedgerIntegrationTest;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;

class PointsIT extends LedgerIntegrationTest {
    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final Path COMMAND_FIXTURES = Path.of("..", "contracts", "fixtures", "game.commands.v1");
    private static final String MINUTE = "2026-12-09T18:04:00Z";
    private static final long MINUTE_EPOCH = 29947324L; // 2026-12-09T18:04Z in whole minutes since the Unix epoch

    @Autowired PointsService service;
    @Autowired PointsJob job;
    @Autowired KafkaTemplate<String, String> kafka;
    @Value("${GAMEDB_URL}") String dbUrl;
    @Value("${GAMEDB_USER}") String dbUser;
    @Value("${GAMEDB_PASSWORD}") String dbPassword;

    @BeforeEach
    void cleanPoints() {
        jdbc.sql("TRUNCATE team_points").update(); // the base class does not empty it
        // the job's bean is shared by all tests and remembers the last minute it sent: forget it so test order does not matter
        ReflectionTestUtils.setField(job, "lastSent", null);
    }

    private void hex(String h3, String owner, int weight, boolean masked) {
        jdbc.sql("INSERT INTO hex (h3, owner_team, weight, masked) VALUES (:h, :o, :w, :m)")
                .param("h", h3).param("o", owner).param("w", weight).param("m", masked).update();
    }

    private Map<String, Long> points(String minute) {
        return jdbc.sql("SELECT team_id, points FROM team_points WHERE minute = :m ORDER BY team_id")
                .param("m", Timestamp.from(Instant.parse(minute))).query((rs, n) -> Map.entry(rs.getString(1), rs.getLong(2)))
                .list().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private BigDecimal teamPoints(String team, String minute) {
        return jdbc.sql("SELECT points FROM team_points WHERE team_id = :t AND minute = :m").param("t", team)
                .param("m", Timestamp.from(Instant.parse(minute))).query(BigDecimal.class).single();
    }

    private void bonusHex(String h3, String owner, String weight, String until) {
        jdbc.sql("INSERT INTO hex (h3, owner_team, weight, bonus_until) VALUES (:h, :o, :w, :u)").param("h", h3).param("o", owner)
                .param("w", new BigDecimal(weight)).param("u", Timestamp.from(Instant.parse(until))).update();
    }

    private long pointsRows(String minute) {
        return jdbc.sql("SELECT count(*) FROM team_points WHERE minute = :m")
                .param("m", Timestamp.from(Instant.parse(minute))).query(Long.class).single();
    }

    /** Every record on game.commands.v1 whose value mentions the text, read from the start of the topic. */
    private List<ConsumerRecord<String, String>> onTopic(String text) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "points-test-" + UUID.randomUUID());
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<ConsumerRecord<String, String>> found = new ArrayList<>();
        try (var consumer = new KafkaConsumer<String, String>(p)) {
            List<TopicPartition> parts = consumer.partitionsFor("game.commands.v1").stream()
                    .map(i -> new TopicPartition(i.topic(), i.partition())).toList();
            consumer.assign(parts);
            consumer.seekToBeginning(parts);
            Map<TopicPartition, Long> end = consumer.endOffsets(parts);
            long deadline = System.nanoTime() + WAIT.toNanos();
            while (parts.stream().anyMatch(tp -> consumer.position(tp) < end.get(tp))) {
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("timed out reading game.commands.v1");
                }
                for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofMillis(200))) {
                    if (r.value().contains(text)) {
                        found.add(r);
                    }
                }
            }
        }
        return found;
    }

    private static String awardId(String minute) {
        return "pts-S1-" + minute;
    }

    private static AwardTeamPoints award(String commandId, String minute) {
        return new AwardTeamPoints(commandId, "S1", minute);
    }

    @Test
    void awardSumsWeightsOfOwnedUnmaskedHexes() {
        hex("hex-blue-1", "BLUE", 1, false);
        hex("hex-blue-2", "BLUE", 1, false);
        hex("hex-blue-masked", "BLUE", 3, true); // would make BLUE 5 if masked hexes were counted
        hex("hex-red", "RED", 2, false);

        service.award(award(awardId(MINUTE), MINUTE));

        assertThat(points(MINUTE)).containsExactlyInAnyOrderEntriesOf(Map.of("BLUE", 2L, "RED", 2L, "GREEN", 0L));
        assertThat(count("team_points")).isEqualTo(3);

        List<JsonNode> events = outbox("TeamPointsAwarded");
        assertThat(events).hasSize(3);
        for (JsonNode e : events) {
            String team = e.path("teamId").asString();
            assertThat(e.path("type").asString()).isEqualTo("TeamPointsAwarded");
            assertThat(e.path("aggregateId").asString()).isEqualTo(team);
            assertThat(e.path("aggregateVersion").asLong()).isEqualTo(MINUTE_EPOCH);
            assertThat(e.path("seasonId").asString()).isEqualTo("S1");
            assertThat(e.path("minute").asString()).isEqualTo(MINUTE);
            assertThat(e.path("points").asLong()).isEqualTo(Map.of("BLUE", 2L, "RED", 2L, "GREEN", 0L).get(team));
            assertThat(e.path("eventId").asString()).isNotBlank();
            assertThat(e.path("ledgerTs").asString()).isNotBlank();
        }
        assertThat(events.stream().map(e -> e.path("teamId").asString())).containsExactlyInAnyOrder("BLUE", "RED", "GREEN");
        // the outbox columns the relay uses: key = aggregate_id = team, version = epoch minute
        assertThat(jdbc.sql("SELECT count(*) FROM domain_event WHERE type = 'TeamPointsAwarded' AND key = aggregate_id AND aggregate_version = :v")
                .param("v", MINUTE_EPOCH).query(Long.class).single()).isEqualTo(3);
    }

    @Test
    void bonusHexCountsItsWeightUntilItExpires() {
        bonusHex("hex-bonus-live", "BLUE", "0.5", "2026-12-09T18:05:00Z"); // bonus_until after the minute: still 0.5

        service.award(award(awardId(MINUTE), MINUTE));

        assertThat(teamPoints("BLUE", MINUTE)).isEqualByComparingTo("0.5");
        JsonNode blue = outbox("TeamPointsAwarded").stream().filter(e -> e.path("teamId").asString().equals("BLUE")).findFirst().orElseThrow();
        assertThat(blue.path("points").asDouble()).isEqualTo(0.5);
        assertThat(jdbc.sql("SELECT payload::text FROM domain_event WHERE type = 'TeamPointsAwarded' AND key = 'BLUE'")
                .query(String.class).single()).containsPattern("\"points\":\\s*0\\.5\\s*[,}]");
    }

    @Test
    void expiredBonusHexCountsAsOne() {
        bonusHex("hex-bonus-edge", "BLUE", "0.5", MINUTE); // bonus_until == minute: expired
        bonusHex("hex-bonus-old", "RED", "2.5", "2026-12-09T18:03:00Z"); // before the minute: expired, 2.5 would show if it counted

        service.award(award(awardId(MINUTE), MINUTE));

        assertThat(teamPoints("BLUE", MINUTE)).isEqualByComparingTo("1");
        assertThat(teamPoints("RED", MINUTE)).isEqualByComparingTo("1");
        for (JsonNode e : outbox("TeamPointsAwarded")) {
            assertThat(e.path("points").asDouble()).isEqualTo(e.path("teamId").asString().equals("GREEN") ? 0 : 1);
        }
    }

    @Test
    void duplicateAwardIsIgnored() {
        hex("hex-blue-1", "BLUE", 1, false);
        service.award(award(awardId(MINUTE), MINUTE));
        service.award(award(awardId(MINUTE), MINUTE));

        assertThat(count("team_points")).isEqualTo(3);
        assertThat(outbox("TeamPointsAwarded")).hasSize(3);
        assertThat(points(MINUTE)).containsEntry("BLUE", 1L);
    }

    @Test
    void fixtureAwardAfterCaptureFixturesGivesBlueOnePoint() throws Exception {
        List<Path> files;
        try (Stream<Path> s = Files.list(COMMAND_FIXTURES)) {
            files = s.filter(f -> f.toString().endsWith(".json")).sorted().toList();
        }
        assertThat(files).hasSize(4);
        for (Path f : files) {
            // same as scripts/replay-fixtures.sh: key = the part of the file name before "__"
            String name = f.getFileName().toString();
            String key = name.substring(0, name.indexOf("__"));
            if (key.equals("points")) {
                // the capture and points keys sit on different partitions: wait until the captures are applied
                await(WAIT, "both capture fixtures handled", () -> count("capture") == 1 && count("domain_event WHERE type = 'CaptureRejected'") == 1);
            }
            kafka.send("game.commands.v1", key, Files.readString(f)).get();
        }
        await(WAIT, "team_points rows", () -> pointsRows(MINUTE) == 3);

        assertThat(points(MINUTE)).containsExactlyInAnyOrderEntriesOf(Map.of("BLUE", 1L, "RED", 0L, "GREEN", 0L));
    }

    @Test
    void tickSendsThePreviousMinuteOnce() {
        int before = onTopic(awardId(MINUTE)).size(); // other tests may have sent this id already

        job.tick(Instant.parse("2026-12-09T18:05:01Z"));
        List<ConsumerRecord<String, String>> sent = onTopic(awardId(MINUTE));
        assertThat(sent).hasSize(before + 1);
        ConsumerRecord<String, String> record = sent.getLast();
        assertThat(record.key()).isEqualTo("points");
        JsonNode cmd = json.readTree(record.value());
        assertThat(cmd.path("type").asString()).isEqualTo("AwardTeamPoints");
        assertThat(cmd.path("commandId").asString()).isEqualTo(awardId(MINUTE));
        assertThat(cmd.path("seasonId").asString()).isEqualTo("S1");
        assertThat(cmd.path("minute").asString()).isEqualTo(MINUTE);
        await(WAIT, "team_points rows", () -> pointsRows(MINUTE) == 3);

        job.tick(Instant.parse("2026-12-09T18:05:30Z")); // same minute again
        assertThat(onTopic(awardId(MINUTE))).hasSize(before + 1);
        assertThat(count("team_points")).isEqualTo(3);
        assertThat(outbox("TeamPointsAwarded")).hasSize(3);
    }

    @Test
    void tickOutsideAnySeasonSendsNothing() {
        int before = onTopic("AwardTeamPoints").size();

        job.tick(Instant.parse("2025-06-01T12:00:30Z")); // S1 starts 2026-11-01

        assertThat(onTopic("AwardTeamPoints")).hasSize(before);
        assertThat(onTopic("pts-S1-2025-06-01T11:59:00Z")).isEmpty();
        assertThat(count("team_points")).isZero();
    }

    @Test
    void onlyTheLockHolderSendsAwards() throws Exception {
        String held = "2026-12-09T19:09:00Z";
        String free = "2026-12-09T19:10:00Z";

        // The job may already hold the lock on its kept connection (an earlier test ticked). Kill that backend:
        // the job drops a dead lock connection on its next tick and tries for a new lock.
        jdbc.sql("""
                SELECT pg_terminate_backend(pid) FROM pg_locks
                WHERE locktype = 'advisory' AND granted AND objid::bigint = (hashtext('cc-ledger-points')::bigint & 4294967295)""")
                .query(Boolean.class).list();

        try (Connection other = DriverManager.getConnection(dbUrl, dbUser, dbPassword)) {
            await(WAIT, "this connection to get the lock", () -> tryLock(other));

            job.tick(Instant.parse("2026-12-09T19:09:30Z")); // sends minute 19:08 if it led: it does not
            job.tick(Instant.parse("2026-12-09T19:10:30Z")); // sends minute 19:09 if it led: it does not
            assertThat(onTopic("pts-S1-2026-12-09T19:0")).isEmpty();
            assertThat(count("team_points")).isZero();
            // unlock explicitly: on close the server releases the lock only when the backend exits, which can be after the next tick
            try (var st = other.createStatement(); ResultSet rs = st.executeQuery("SELECT pg_advisory_unlock(hashtext('cc-ledger-points'))")) {
                rs.next();
                assertThat(rs.getBoolean(1)).isTrue();
            }
        }

        job.tick(Instant.parse("2026-12-09T19:11:30Z"));
        List<ConsumerRecord<String, String>> sent = onTopic(awardId(free));
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst().key()).isEqualTo("points");
        await(WAIT, "team_points rows", () -> pointsRows(free) == 3);
        assertThat(pointsRows(held)).isZero();
    }

    private static boolean tryLock(Connection c) {
        try (var st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT pg_try_advisory_lock(hashtext('cc-ledger-points'))")) {
            rs.next();
            return rs.getBoolean(1);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
