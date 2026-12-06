package cityconquest.engine.hex;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import cityconquest.engine.Team;
import com.typesafe.config.ConfigFactory;
import org.apache.pekko.actor.testkit.typed.javadsl.ActorTestKit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * H5 (design §3.6): "Duplicate or replayed positions after reconnect. Prevention: deviceSeq per device; older
 * dropped. Test: chaos mode replays the last 60 s of positions on reconnect → progress identical to a clean run."
 *
 * <p>The same ten minutes of play go through two engines: once clean, once with the chaos of the design's chaos
 * scenario (§3.15: "10% duplicate positions, replay on reconnect"): 10% of positions sent twice, and every player
 * reconnecting every 90–150 s and sending its last 60 s of positions again, oldest first, before its next one. 36
 * players of three teams walk between four neighbouring hexes, one position every 2 s; the model ledger accepts the
 * captures. Every hex.progress.v1 record and every capture must be the same in both runs.
 */
class H5ReplayTest {
    /** A hex and three of its neighbours. */
    static final List<String> HEXES = neighbours("891e1928ecfffff", 4);
    static final int PLAYERS = 36;
    static final int SECONDS = 600;

    static ActorTestKit kit;

    @BeforeAll
    static void start() {
        kit = ActorTestKit.create(ConfigFactory.load());
    }

    @AfterAll
    static void stop() {
        kit.shutdownTestKit();
    }

    /** One player's position: the hex it is in, with its device sequence number. */
    record Fix(String playerId, String h3, long deviceSeq) {}

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5})
    void replayingTheLastSixtySecondsOnReconnectGivesTheSameProgressAsACleanRun(long seed) {
        List<List<Fix>> play = play(new Random(seed));
        Result clean = run("h5-clean-" + seed, play, null);
        Result chaos = run("h5-chaos-" + seed, play, new Random(seed * 31));

        assertThat(chaos.duplicates).as("duplicates sent").isGreaterThan(SECONDS / 2 * PLAYERS / 20);
        assertThat(chaos.replayed).as("replayed positions").isGreaterThan(PLAYERS * 3 * 25);
        assertThat(clean.captures).as("the play captures hexes").isNotEmpty();
        // hexes tick in parallel, so records of different hexes interleave freely: compare each hex's own sequence
        assertThat(chaos.progress).as("hex.progress.v1 per hex, record by record").isEqualTo(clean.progress);
        assertThat(chaos.captures).as("captures per hex").isEqualTo(clean.captures);
        assertThat(chaos.stale).as("every duplicate and replay dropped").isEqualTo(chaos.duplicates + chaos.replayed);
        assertThat(clean.stale).isZero();
    }

    record Result(Map<String, List<HexSnapshot>> progress, Map<String, List<Capture>> captures, long stale,
                  long duplicates, long replayed) {}

    /** Ten minutes of play: per second, the positions sent in it. Players walk to a neighbouring hex now and then. */
    static List<List<Fix>> play(Random random) {
        String[] at = new String[PLAYERS];
        long[] seq = new long[PLAYERS];
        for (int p = 0; p < PLAYERS; p++) at[p] = HEXES.get(random.nextInt(HEXES.size()));
        List<List<Fix>> seconds = new ArrayList<>();
        for (int s = 0; s < SECONDS; s++) {
            List<Fix> sent = new ArrayList<>();
            for (int p = 0; p < PLAYERS; p++) {
                if ((s + p) % 2 != 0) continue; // every 2 s, players spread over both seconds
                if (random.nextInt(40) == 0) at[p] = HEXES.get(random.nextInt(HEXES.size()));
                sent.add(new Fix(id(p), at[p], 1000 + ++seq[p]));
            }
            seconds.add(sent);
        }
        return seconds;
    }

    static List<String> neighbours(String centre, int n) {
        try {
            return com.uber.h3core.H3Core.newInstance().gridDisk(centre, 1).stream().limit(n).toList();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static String id(int p) {
        return "p%02d".formatted(p);
    }

    /** Plays {@code play}; with {@code chaos}, adds the duplicates and the replays on reconnect. */
    static Result run(String name, List<List<Fix>> play, Random chaos) {
        long duplicates = 0, replayed = 0;
        try (EngineHarness engine = new EngineHarness(kit, name)) {
            for (int p = 0; p < PLAYERS; p++) engine.join(id(p), Team.values()[p % 3]);
            List<ArrayDeque<Fix>> recent = new ArrayList<>();
            int[] reconnectAt = new int[PLAYERS];
            for (int p = 0; p < PLAYERS; p++) {
                recent.add(new ArrayDeque<>());
                if (chaos != null) reconnectAt[p] = 60 + chaos.nextInt(91);
            }
            for (int s = 0; s < play.size(); s++) {
                for (Fix f : play.get(s)) {
                    int p = Integer.parseInt(f.playerId().substring(1));
                    if (chaos != null && s >= reconnectAt[p]) {
                        // back online: the last 60 s again, oldest first, then the new position
                        for (Fix old : recent.get(p)) {
                            engine.ping(old.playerId(), old.h3(), old.deviceSeq());
                            replayed++;
                        }
                        reconnectAt[p] = s + 90 + chaos.nextInt(61);
                    }
                    engine.ping(f.playerId(), f.h3(), f.deviceSeq());
                    if (chaos != null) {
                        if (chaos.nextInt(10) == 0) {
                            engine.ping(f.playerId(), f.h3(), f.deviceSeq()); // the same deviceSeq again
                            duplicates++;
                        }
                        recent.get(p).addLast(f);
                        while (recent.get(p).size() > 30) recent.get(p).removeFirst(); // 60 s at one position per 2 s
                    }
                }
                engine.tick();
            }
            Map<String, List<HexSnapshot>> progress = new TreeMap<>();
            for (HexSnapshot h : engine.progress()) progress.computeIfAbsent(h.h3(), k -> new ArrayList<>()).add(h);
            Map<String, List<Capture>> captures = new TreeMap<>();
            for (var c : engine.sent) captures.computeIfAbsent(c.capture().h3(), k -> new ArrayList<>()).add(c.capture());
            return new Result(progress, captures, engine.metrics.pingsStale.get(), duplicates, replayed);
        }
    }
}
