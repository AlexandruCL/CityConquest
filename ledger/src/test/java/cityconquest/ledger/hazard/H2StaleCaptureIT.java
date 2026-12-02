package cityconquest.ledger.hazard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

import cityconquest.ledger.support.LedgerIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.node.ObjectNode;

/**
 * H2: a restarted engine resends captures with an old seenOwnerVersion. 20 hexes in 5 regions, 10 commands each: four
 * rounds (sizes 3, 3, 2, 2 in a seeded order) of two or three teams that all saw the same owner version. The rounds of a
 * hex stay in order; inside a round, and across the hexes of a region, the order is shuffled. Per hex the ledger must
 * accept exactly one command per round and answer every other with CaptureRejected STALE.
 */
class H2StaleCaptureIT extends LedgerIntegrationTest {
    private static final long SEED = 20261209L;
    private static final List<String> TEAMS = List.of("RED", "BLUE", "GREEN");

    @Autowired KafkaTemplate<String, String> kafka;

    @Test
    void ledgerNeverAcceptsTwoCapturesForOneVersion() throws Exception {
        Random random = new Random(SEED);
        Map<String, Set<String>> idsByHex = new TreeMap<>(); // every command id sent per hex
        Map<String, List<List<ObjectNode>>> regions = new TreeMap<>(); // region -> per round -> commands of all its hexes
        for (int h = 0; h < 20; h++) {
            String regionDigits = "fd2%03x".formatted(h / 4);
            String h3 = HazardSupport.h3(regionDigits, "%06x".formatted(h));
            List<Integer> sizes = new ArrayList<>(List.of(3, 3, 2, 2));
            Collections.shuffle(sizes, random);
            Set<String> ids = new HashSet<>();
            idsByHex.put(h3, ids);
            List<List<ObjectNode>> rounds = regions.computeIfAbsent(cityconquest.ledger.hex.Region.of(h3), r -> newRounds());
            for (int r = 0; r < 4; r++) {
                List<String> teams = new ArrayList<>(TEAMS);
                Collections.shuffle(teams, random);
                for (String team : teams.subList(0, sizes.get(r))) {
                    String id = "h2-" + h3 + "-r" + r + "-" + team;
                    ids.add(id);
                    // all commands of round r saw owner version r, as if the engine had not heard of the winner yet
                    rounds.get(r).add(HazardSupport.captureCompleted(id, h3, team, null, r, "h2_player",
                            "2026-12-09T18:03:%02d.004Z".formatted(10 + r)));
                }
            }
        }
        int sent = 0;
        for (var region : regions.entrySet()) {
            for (List<ObjectNode> round : region.getValue()) {
                Collections.shuffle(round, random); // across the hexes of the region and the teams of a round; hex order of rounds is kept
                for (ObjectNode cmd : round) {
                    kafka.send("game.commands.v1", region.getKey(), cmd.toString()).get();
                    sent++;
                }
            }
        }
        assertThat(sent).isEqualTo(200);
        await(Duration.ofSeconds(60), "200 commands processed", () -> count("processed_command") == 200);

        long accepted = 0;
        long rejected = 0;
        for (var hex : idsByHex.entrySet()) {
            String h3 = hex.getKey();
            List<Long> versions = jdbc.sql("SELECT version FROM capture WHERE h3 = :h AND status = 'ACCEPTED' ORDER BY version")
                    .param("h", h3).query(Long.class).list();
            long n = versions.size();
            assertThat(versions).as("accepted versions of %s", h3).isEqualTo(java.util.stream.LongStream.rangeClosed(1, n).boxed().toList());
            assertThat(jdbc.sql("SELECT owner_version FROM hex WHERE h3 = :h").param("h", h3).query(Long.class).single())
                    .as("owner_version of %s", h3).isEqualTo(n);
            assertThat(n).as("one accepted command per round of %s", h3).isEqualTo(4);

            List<String> acceptedIds = jdbc.sql("SELECT id FROM capture WHERE h3 = :h").param("h", h3).query(String.class).list();
            List<Map<String, Object>> rejections = jdbc.sql("""
                    SELECT payload->>'captureId' AS id, payload->>'reason' AS reason FROM domain_event
                    WHERE type = 'CaptureRejected' AND aggregate_id = :h""").param("h", h3).query().listOfRows();
            assertThat(rejections).as("rejections of %s", h3).hasSize(hex.getValue().size() - (int) n);
            assertThat(rejections).extracting(r -> r.get("reason")).containsOnly("STALE");
            Set<String> seen = new HashSet<>(acceptedIds);
            rejections.forEach(r -> seen.add((String) r.get("id")));
            assertThat(seen).as("each command of %s ended exactly one way", h3).isEqualTo(hex.getValue());
            accepted += n;
            rejected += rejections.size();
        }
        System.out.printf("H2 seed=%d hexes=%d commands=%d accepted=%d rejectedStale=%d%n", SEED, idsByHex.size(), sent, accepted, rejected);
        assertThat(accepted + rejected).isEqualTo(200);
    }

    private static List<List<ObjectNode>> newRounds() {
        List<List<ObjectNode>> rounds = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            rounds.add(new ArrayList<>());
        }
        return rounds;
    }
}
