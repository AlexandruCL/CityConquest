package cityconquest.engine.hex;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import cityconquest.engine.EngineMetrics;
import cityconquest.engine.Team;
import cityconquest.engine.kafka.Json;
import com.typesafe.config.ConfigFactory;
import com.uber.h3core.H3Core;
import org.apache.pekko.actor.testkit.typed.javadsl.ActorTestKit;
import org.apache.pekko.actor.testkit.typed.javadsl.TestProbe;
import org.apache.pekko.actor.typed.ActorRef;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * H6 (design §3.6): "Hot hex: 400 players in one hex. Prevention: positions update a presence map (O(1)); progress
 * computed once per tick from counts; mailbox keeps only the newest position per player. Test: 400 bots in Piața
 * Victoriei → tick duration p99 < 20 ms; other hexes unaffected."
 *
 * <p>The design's headline load (§3.6): 2,000 players, 400 of them from three teams in the Piața Victoriei hex and
 * 1,600 spread four to a hex over 400 hexes around it, on a real-time actor system. Time runs ten times faster than
 * in the game (a tick every 100 ms, a position from every player every 200 ms: 10,000 positions a second, 2,000 of
 * them into the hot hex), and every tick serialises its hex.progress.v1 record as the service does.
 */
class H6HotHexTest {
    static final Duration TICK = Duration.ofMillis(100);
    static final Duration PING_EVERY = Duration.ofMillis(200);
    static final Duration RUN = Duration.ofSeconds(15);
    static final int HOT = 400, OTHER_HEXES = 400, PER_OTHER_HEX = 4;

    static ActorTestKit kit;

    @BeforeAll
    static void start() {
        kit = ActorTestKit.create("h6", ConfigFactory.load());
    }

    @AfterAll
    static void stop() {
        kit.shutdownTestKit();
    }

    record Player(String id, String h3, Team team) {}

    @Test
    void fourHundredPlayersInPiataVictorieiKeepTheTickP99UnderTwentyMsAndOtherHexesUnaffected() throws Exception {
        H3Core h3 = H3Core.newInstance();
        String hot = h3.latLngToCellAddress(45.75372, 21.22571, 9);
        List<String> others = h3.gridDisk(hot, 12).stream().filter(c -> !c.equals(hot)).limit(OTHER_HEXES).toList();
        List<Player> players = new ArrayList<>();
        for (int i = 0; i < HOT; i++) players.add(new Player("hot_%03d".formatted(i), hot, Team.values()[i % 3]));
        for (int i = 0; i < OTHER_HEXES * PER_OTHER_HEX; i++) {
            players.add(new Player("city_%04d".formatted(i), others.get(i / PER_OTHER_HEX), Team.values()[i % 3]));
        }

        Json json = new Json();
        AtomicLong bytes = new AtomicLong();
        HexOutbound out = new HexOutbound() { // the service's serialisation, without Kafka
            @Override
            public void progress(HexProgress p) {
                bytes.addAndGet(json.progress(p).length());
            }

            @Override
            public void capture(CaptureCompleted c) {
                bytes.addAndGet(json.capture(c).length());
            }
        };
        EngineMetrics metrics = new EngineMetrics();
        long droppedBefore = LatestPositionMailbox.DROPPED.get();
        ActorRef<HexManager.Command> manager = kit.spawn(
                HexManager.create(new Rules(10, 25, 2, 10, 15), TICK, Duration.ZERO, out, Clock.systemUTC(), metrics), "engine");
        for (Player p : players) manager.tell(new HexManager.PlayerJoined(p.id(), p.team()));

        long started = System.nanoTime();
        long seq = 0;
        while (System.nanoTime() - started < RUN.toNanos()) {
            long round = System.nanoTime();
            seq++;
            for (Player p : players) manager.tell(new HexManager.Ping(p.id(), p.h3(), null, null, seq, 4.0));
            long left = PING_EVERY.toNanos() - (System.nanoTime() - round);
            if (left > 0) Thread.sleep(Duration.ofNanos(left));
        }
        double seconds = (System.nanoTime() - started) / 1e9;

        HexActor.Live hotHex = live(manager, hot).orElseThrow();
        System.out.printf("H6: %d positions in %.1f s; hot hex %s: presence %s, %d ticks, tick p99 %.3f ms; all hexes: "
                        + "tick p99 %.3f ms over %d ticks%n", seq * players.size(), seconds, hot,
                hotHex.hex().presence(), hotHex.ticks(), hotHex.tickP99Ms(), metrics.tickP99Ms(),
                metrics.snapshot().get("ticks"));

        assertThat(hotHex.hex().presence().values().stream().mapToInt(Integer::intValue).sum()).as("present in the hot hex")
                .isEqualTo(HOT);
        assertThat(hotHex.tickP99Ms()).as("hot hex tick p99 (ms)").isLessThan(20);
        long expectedTicks = (long) (seconds * 1000 / TICK.toMillis());
        assertThat(hotHex.ticks()).as("the hot hex keeps its tick").isGreaterThanOrEqualTo(expectedTicks * 8 / 10);

        // other hexes unaffected: each keeps its own tick and its four players, and its ticks stay fast
        for (String other : others) {
            HexActor.Live hex = live(manager, other).orElseThrow();
            assertThat(hex.hex().presence().values().stream().mapToInt(Integer::intValue).sum()).as(other).isEqualTo(PER_OTHER_HEX);
            assertThat(hex.ticks()).as("ticks of %s", other).isGreaterThanOrEqualTo(expectedTicks * 8 / 10);
            assertThat(hex.tickP99Ms()).as("tick p99 of %s", other).isLessThan(20);
        }
        assertThat(metrics.tickP99Ms()).as("tick p99 of all hexes (ms)").isLessThan(20);
        assertThat(LatestPositionMailbox.DROPPED.get() - droppedBefore).as("positions dropped by a full mailbox").isZero();
        assertThat(bytes.get()).as("hex.progress.v1 records written").isPositive();
    }

    static Optional<HexActor.Live> live(ActorRef<HexManager.Command> manager, String h3) {
        TestProbe<Optional<HexActor.Live>> reply = kit.createTestProbe();
        manager.tell(new HexManager.GetLive(h3, reply.ref()));
        return reply.receiveMessage(Duration.ofSeconds(10));
    }
}
