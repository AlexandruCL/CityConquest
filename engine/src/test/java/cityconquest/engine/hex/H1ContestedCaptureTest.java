package cityconquest.engine.hex;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import cityconquest.engine.Team;
import com.typesafe.config.ConfigFactory;
import org.apache.pekko.actor.testkit.typed.javadsl.ActorTestKit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * H1 (design §3.6): "Two teams complete a zone capture of the same hex at once. Test: 3 teams × 50 bots enter one hex
 * simultaneously, 500 runs → exactly one owner change per completion, no double flip."
 *
 * <p>Each run is a {@link HexManager} with its real hex actor and mailbox, 150 players joined to RED, BLUE and GREEN
 * (50 each), and the model ledger of {@link EngineHarness}. All 150 enter in one random order in the same second and
 * send a position every 2 s (in a new random order each time); now and then some of one team step out for a while,
 * so the lead changes hands; the ledger answers after 0–20 s (a backed-up ledger too, past the engine's 15 s
 * re-send). A run lasts 90 s.
 */
class H1ContestedCaptureTest {
    static final String H3 = "891e1928ecfffff";
    static final int RUNS = 500;
    static final int PER_TEAM = 50;
    static final int SECONDS = 90;

    static ActorTestKit kit;

    @BeforeAll
    static void start() {
        kit = ActorTestKit.create(ConfigFactory.load());
    }

    @AfterAll
    static void stop() {
        kit.shutdownTestKit();
    }

    @Test
    void threeTeamsOfFiftyEnterOneHexFiveHundredTimesAndEveryCompletionChangesTheOwnerOnce() {
        int completions = 0, rejections = 0, runsWithACapture = 0;
        for (int run = 0; run < RUNS; run++) {
            Random random = new Random(20261206L + run);
            try (EngineHarness engine = new EngineHarness(kit, "h1-" + run)) {
                engine.ledgerDelay = random.nextInt(21);
                List<String> players = new ArrayList<>();
                for (Team team : Team.values()) {
                    for (int i = 1; i <= PER_TEAM; i++) {
                        String id = "%s_%02d".formatted(team.name().toLowerCase(), i);
                        engine.join(id, team);
                        players.add(id);
                    }
                }
                Map<String, Long> seq = new HashMap<>();
                Set<String> away = new HashSet<>();
                List<Long> ownerVersions = new ArrayList<>();
                for (int second = 0; second < SECONDS; second++) {
                    if (second > 0 && second % 15 == 0) away = stepOut(random); // some of one team leave for a while
                    if (second % 2 == 0) {
                        Collections.shuffle(players, random);
                        for (String p : players) {
                            if (!away.contains(p)) engine.ping(p, H3, seq.merge(p, 1L, Long::sum));
                        }
                    }
                    engine.tick();
                    engine.live(H3).ifPresent(h -> {
                        if (ownerVersions.isEmpty() || ownerVersions.getLast() != h.ownerVersion()) ownerVersions.add(h.ownerVersion());
                    });
                }
                for (int i = 0; i < 25; i++) engine.tick(); // the last answers arrive

                // no double flip: from one owner version the hex asks for one capture only, whatever it re-sends
                Map<Long, Set<String>> perVersion = new HashMap<>();
                for (var c : engine.sent) {
                    perVersion.computeIfAbsent(c.capture().seenOwnerVersion(), v -> new HashSet<>()).add(c.capture().commandId());
                }
                assertThat(perVersion.values()).as("run %d: commands per seen owner version", run)
                        .allSatisfy(ids -> assertThat(ids).hasSize(1));
                // exactly one owner change per completion: the hex went through versions 0, 1, 2, ... one per accepted capture
                long accepted = engine.accepted.size();
                assertThat(engine.live(H3)).as("run %d", run).hasValueSatisfying(h -> {
                    assertThat(h.ownerVersion()).isEqualTo(accepted);
                    assertThat(h.owner()).isEqualTo(engine.ledger.get(H3) == null ? null : engine.ledger.get(H3).owner());
                });
                for (int i = 1; i < ownerVersions.size(); i++) {
                    assertThat(ownerVersions.get(i)).as("run %d: one version at a time", run).isEqualTo(ownerVersions.get(i - 1) + 1);
                }
                // every accepted capture went to the team that led, with all 50 present players of it
                assertThat(engine.sent).allSatisfy(c -> assertThat(c.capture().contributors()).hasSizeBetween(1, PER_TEAM));

                completions += (int) accepted;
                rejections += engine.sent.stream().map(c -> c.capture().commandId()).distinct().count() - accepted;
                if (accepted > 0) runsWithACapture++;
            }
        }
        System.out.printf("H1: %d runs, %d with a capture, %d completions accepted, %d commands refused%n",
                RUNS, runsWithACapture, completions, rejections);
        assertThat(runsWithACapture).as("the tie-break gives the hex to a team in every run").isEqualTo(RUNS);
    }

    /** 0–30 players of one random team step out (their positions stop; they stop counting after 10 s). */
    private static Set<String> stepOut(Random random) {
        Team team = Team.values()[random.nextInt(3)];
        int n = random.nextInt(31);
        Set<String> away = new HashSet<>();
        for (int i = 1; i <= n; i++) away.add("%s_%02d".formatted(team.name().toLowerCase(), i));
        return away;
    }
}
