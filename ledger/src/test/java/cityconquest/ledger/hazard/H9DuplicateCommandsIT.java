package cityconquest.ledger.hazard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;

import cityconquest.ledger.hex.Region;
import cityconquest.ledger.support.LedgerIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.node.ObjectNode;

/**
 * H9: a clean run and a run with 10% of the captures sent twice and every award sent twice end in the same state. The
 * list is 300 CaptureCompleted over 30 hexes (6 regions), fixed seed, engineTs fixed (not wall-clock). Captures go
 * first and are waited for, then the awards of three minutes (they sit on another partition).
 */
class H9DuplicateCommandsIT extends LedgerIntegrationTest {
    private static final long SEED = 9L;
    private static final Duration WAIT = Duration.ofSeconds(60);
    private static final List<String> TEAMS = List.of("RED", "BLUE", "GREEN");
    private static final String[] MINUTES = {"2026-12-09T18:04:00Z", "2026-12-09T18:05:00Z", "2026-12-09T18:06:00Z"};

    @Autowired KafkaTemplate<String, String> kafka;

    private record Msg(String key, String value) {}

    @Test
    void duplicatesGiveTheSamePointsAsACleanRun() throws Exception {
        List<Msg> captures = captureList();
        assertThat(captures).hasSize(300);
        List<Msg> awards = new ArrayList<>();
        for (String minute : MINUTES) {
            awards.add(new Msg("points", json.createObjectNode().put("type", "AwardTeamPoints")
                    .put("commandId", "pts-S1-" + minute).put("seasonId", "S1").put("minute", minute).toString()));
        }

        jdbc.sql("TRUNCATE team_points").update(); // @BeforeEach emptied the other four tables
        run(captures, awards);
        Map<String, Object> clean = snapshot();

        truncateAll();
        List<Msg> noisy = new ArrayList<>(captures);
        Random random = new Random(SEED + 1);
        int duplicated = 0;
        for (int i = 0; i < captures.size(); i++) {
            if (random.nextInt(10) == 0) {
                // a copy of the same command, later in the same key's order (the list is one sequence per key)
                int at = noisy.indexOf(captures.get(i)) + 1 + random.nextInt(5);
                noisy.add(Math.min(at, noisy.size()), captures.get(i));
                duplicated++;
            }
        }
        List<Msg> awardsTwice = new ArrayList<>();
        awards.forEach(a -> {
            awardsTwice.add(a);
            awardsTwice.add(a);
        });
        run(noisy, awardsTwice);
        Map<String, Object> dirty = snapshot();

        System.out.printf("H9 seed=%d captures=%d duplicatedCaptures=%d awards=%d sentTwice=%d%n  clean: hex=%d capture=%d team_points=%d events=%s%n  dirty: hex=%d capture=%d team_points=%d events=%s%n",
                SEED, captures.size(), duplicated, awards.size(), awardsTwice.size(),
                ((List<?>) clean.get("hex")).size(), ((List<?>) clean.get("capture")).size(), ((List<?>) clean.get("team_points")).size(), clean.get("events"),
                ((List<?>) dirty.get("hex")).size(), ((List<?>) dirty.get("capture")).size(), ((List<?>) dirty.get("team_points")).size(), dirty.get("events"));
        assertThat(((List<?>) clean.get("team_points"))).hasSize(9);
        assertThat(((List<?>) clean.get("hex"))).hasSize(30);
        assertThat(duplicated).isGreaterThan(15);
        assertThat(dirty.get("hex")).isEqualTo(clean.get("hex"));
        assertThat(dirty.get("team_points")).isEqualTo(clean.get("team_points"));
        assertThat(dirty.get("capture")).isEqualTo(clean.get("capture"));
        assertThat(dirty.get("events")).isEqualTo(clean.get("events"));
    }

    /** 10 commands per hex: seen is the version the engine believes, sometimes one behind (then it is STALE). */
    private List<Msg> captureList() {
        Random random = new Random(SEED);
        List<List<Msg>> perHex = new ArrayList<>();
        Instant ts = Instant.parse("2026-12-09T18:00:00Z");
        int n = 0;
        for (int h = 0; h < 30; h++) {
            String h3 = HazardSupport.h3("fd4%03x".formatted(h / 5), "%06x".formatted(h));
            List<Msg> seq = new ArrayList<>();
            long owner = 0;
            for (int k = 0; k < 10; k++) {
                boolean stale = owner > 0 && random.nextInt(10) < 3;
                String id = "h9-%s-%02d".formatted(h3, k);
                ObjectNode c = HazardSupport.captureCompleted(id, h3, TEAMS.get(random.nextInt(3)), null,
                        stale ? owner - 1 : owner, "h9_player", ts.plusSeconds(n++).toString());
                seq.add(new Msg(Region.of(h3), c.toString()));
                if (!stale) {
                    owner++;
                }
            }
            perHex.add(seq);
        }
        // interleave the hexes: draw the next command of a random hex that still has some (per-hex order is kept)
        List<Msg> all = new ArrayList<>();
        List<Integer> pool = new ArrayList<>();
        for (int h = 0; h < 30; h++) {
            pool.addAll(Collections.nCopies(10, h));
        }
        Collections.shuffle(pool, random);
        int[] next = new int[30];
        for (int h : pool) {
            all.add(perHex.get(h).get(next[h]++));
        }
        return all;
    }

    private void run(List<Msg> captures, List<Msg> awards) throws Exception {
        for (Msg m : captures) {
            kafka.send("game.commands.v1", m.key(), m.value()).get();
        }
        HazardSupport.awaitDrained(bootstrap(), "game.commands.v1", WAIT);
        await(WAIT, "300 captures processed", () -> count("processed_command") == 300);
        for (Msg m : awards) {
            kafka.send("game.commands.v1", m.key(), m.value()).get();
        }
        HazardSupport.awaitDrained(bootstrap(), "game.commands.v1", WAIT);
        await(WAIT, "9 team_points rows", () -> count("team_points") == 9);
    }

    private void truncateAll() {
        jdbc.sql("TRUNCATE capture, hex, domain_event, processed_command, team_points").update();
    }

    /** Rows without wall-clock or random columns (captured_at, event ids, seq, ledgerTs). */
    private Map<String, Object> snapshot() {
        return Map.of(
                "hex", jdbc.sql("SELECT h3, owner_team, owner_version, weight, masked FROM hex ORDER BY h3").query().listOfRows(),
                "team_points", jdbc.sql("SELECT season_id, team_id, minute, points FROM team_points ORDER BY season_id, team_id, minute").query().listOfRows(),
                "capture", jdbc.sql("SELECT id, h3, from_team, to_team, contributors::text AS contributors, engine_ts, status, version FROM capture ORDER BY id").query().listOfRows(),
                "events", jdbc.sql("SELECT type, count(*) AS n FROM domain_event GROUP BY type ORDER BY type").query().listOfRows());
    }
}
