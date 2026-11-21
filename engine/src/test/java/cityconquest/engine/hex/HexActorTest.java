package cityconquest.engine.hex;

import static cityconquest.engine.Team.BLUE;
import static cityconquest.engine.Team.GREEN;
import static cityconquest.engine.Team.RED;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import cityconquest.engine.EngineMetrics;
import cityconquest.engine.Team;
import com.typesafe.config.ConfigFactory;
import org.apache.pekko.actor.testkit.typed.javadsl.ActorTestKit;
import org.apache.pekko.actor.testkit.typed.javadsl.ManualTime;
import org.apache.pekko.actor.testkit.typed.javadsl.TestProbe;
import org.apache.pekko.actor.typed.ActorRef;
import org.apache.pekko.actor.typed.MailboxSelector;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** HexActor and HexManager on Pekko's ActorTestKit with manual time: one {@code timePasses(1s)} is one tick. */
class HexActorTest {
    static final String H3 = "891e1928ecfffff";
    static final String REGION = "861e1928fffffff";
    static final Duration TICK = Duration.ofSeconds(1);
    static final Rules RULES = new Rules(10, 25, 2, 10, 15);
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-21T10:00:00.000Z"), ZoneOffset.UTC);

    static ActorTestKit kit;
    static ManualTime time;

    @BeforeAll
    static void start() {
        kit = ActorTestKit.create(ManualTime.config().withFallback(ConfigFactory.load()));
        time = ManualTime.get(kit.system());
    }

    @AfterAll
    static void stop() {
        kit.shutdownTestKit();
    }

    /** Spawns a hex with the real mailbox and waits until its timer is set up. */
    ActorRef<HexActor.Command> hex(String name, Team owner, long version, TestProbe<Object> out) {
        ActorRef<HexActor.Command> hex = kit.spawn(
                HexActor.create(H3, REGION, owner, version, false, RULES, TICK, new ProbeOutbound(out.ref()), CLOCK, n -> {}),
                name, MailboxSelector.fromConfig(HexManager.HEX_MAILBOX));
        snapshot(hex);
        return hex;
    }

    static HexSnapshot snapshot(ActorRef<HexActor.Command> hex) {
        TestProbe<HexSnapshot> reply = kit.createTestProbe();
        hex.tell(new HexActor.GetSnapshot(reply.ref()));
        return reply.receiveMessage();
    }

    /** One tick; returns what the hex published during it. */
    static List<Object> tick(ActorRef<HexActor.Command> hex, TestProbe<Object> out) {
        time.timePasses(TICK);
        snapshot(hex); // the tick has been handled once the snapshot comes back
        List<Object> published = new ArrayList<>();
        for (Object m = poll(out); m != null; m = poll(out)) published.add(m);
        return published;
    }

    private static Object poll(TestProbe<Object> out) {
        try {
            return out.receiveMessage(Duration.ofMillis(50));
        } catch (AssertionError none) {
            return null;
        }
    }

    @Test
    void aTickPublishesProgressOnlyWhenTheHexChanged() {
        TestProbe<Object> out = kit.createTestProbe();
        ActorRef<HexActor.Command> hex = hex("changed", null, 0, out);

        assertThat(tick(hex, out)).as("nothing happened yet: the first snapshot is published").hasSize(1);
        assertThat(tick(hex, out)).as("still nothing").isEmpty();

        hex.tell(new HexActor.Position("pl_1", BLUE, 0));
        List<Object> published = tick(hex, out);
        assertThat(published).singleElement().isInstanceOfSatisfying(HexOutbound.HexProgress.class, p -> {
            assertThat(p.hex().progress()).containsEntry(BLUE, 10);
            assertThat(p.hex().presence()).containsEntry(BLUE, 1);
            assertThat(p.hex().contested()).isTrue();
            assertThat(p.occurredAt()).isEqualTo("2026-11-21T10:00:00Z");
        });
    }

    @Test
    void aLonePlayerCapturesInTenTicksAndTheHexSendsOneCommand() {
        TestProbe<Object> out = kit.createTestProbe();
        ActorRef<HexActor.Command> hex = hex("lone", RED, 7, out);
        tick(hex, out);

        List<HexOutbound.CaptureCompleted> captures = new ArrayList<>();
        long lastVersion = 0;
        for (int t = 1; t <= 14; t++) {
            hex.tell(new HexActor.Position("pl_9", GREEN, 2));
            for (Object m : tick(hex, out)) {
                if (m instanceof HexOutbound.CaptureCompleted c) captures.add(c);
                if (m instanceof HexOutbound.HexProgress p) {
                    assertThat(p.version()).isGreaterThan(lastVersion); // rises even on a fixed clock
                    lastVersion = p.version();
                }
            }
            if (t == 10) assertThat(captures).as("captured on tick 10").hasSize(1);
        }
        assertThat(captures).singleElement().satisfies(c -> {
            assertThat(c.capture().commandId()).isEqualTo("cap-891e1928ecfffff-7-GREEN");
            assertThat(c.capture().fromTeam()).isEqualTo(RED);
            assertThat(c.capture().contributors()).containsExactly(new Contributor("pl_9", 2));
            assertThat(c.engineTs()).isEqualTo("2026-11-21T10:00:00Z");
        });

        hex.tell(new HexActor.OwnerChanged(GREEN, 8, false));
        assertThat(snapshot(hex).owner()).isEqualTo(GREEN);
        assertThat(snapshot(hex).progress().values()).containsOnly(0);
    }

    @Test
    void tieBreakTheEarlierTeamTakesAnEvenlyHeldHex() {
        TestProbe<Object> out = kit.createTestProbe();
        ActorRef<HexActor.Command> hex = hex("tie", null, 0, out);
        List<HexOutbound.CaptureCompleted> captures = new ArrayList<>();
        for (int t = 0; t < 12; t++) {
            hex.tell(new HexActor.Position("r1", RED, 0)); // RED was there first
            hex.tell(new HexActor.Position("b1", BLUE, 0));
            for (Object m : tick(hex, out)) if (m instanceof HexOutbound.CaptureCompleted c) captures.add(c);
        }
        assertThat(captures).singleElement().satisfies(c -> assertThat(c.capture().toTeam()).isEqualTo(RED));
        assertThat(snapshot(hex).progress()).containsEntry(BLUE, 0);
    }

    static Optional<HexSnapshot> live(ActorRef<HexManager.Command> manager, String h3) {
        TestProbe<Optional<HexSnapshot>> reply = kit.createTestProbe();
        manager.tell(new HexManager.GetLive(h3, reply.ref()));
        return reply.receiveMessage();
    }

    ActorRef<HexManager.Command> manager(String name, TestProbe<Object> out, EngineMetrics metrics) {
        return kit.spawn(HexManager.create(RULES, TICK, new ProbeOutbound(out.ref()), CLOCK, metrics), name);
    }

    @Test
    void theManagerDropsReplayedPositionsAndPositionsWithoutATeam() {
        EngineMetrics metrics = new EngineMetrics();
        ActorRef<HexManager.Command> manager = manager("replays", kit.createTestProbe(), metrics);
        manager.tell(new HexManager.Ping("p1", H3, BLUE, 0L, 5L, 3.0));
        manager.tell(new HexManager.Ping("p1", H3, BLUE, 0L, 5L, 3.0));  // replay
        manager.tell(new HexManager.Ping("p1", H3, BLUE, 0L, 4L, 3.0));  // older
        manager.tell(new HexManager.Ping("p2", H3, null, null, 1L, 3.0)); // no team, no PlayerJoined

        assertThat(live(manager, H3)).hasValueSatisfying(h -> assertThat(h.presence()).containsEntry(BLUE, 1));
        assertThat(metrics.pingsStale.get()).isEqualTo(2);
        assertThat(metrics.pingsWithoutTeam.get()).isEqualTo(1);
        assertThat(live(manager, "891e1928ed3ffff")).isEmpty();
    }

    @Test
    void theLedgersPlayerJoinedSetsTheTeamAndPlayerSanctionedDropsThePresence() {
        EngineMetrics metrics = new EngineMetrics();
        ActorRef<HexManager.Command> manager = manager("ledger-facts", kit.createTestProbe(), metrics);
        manager.tell(new HexManager.PlayerJoined("p1", GREEN));
        manager.tell(new HexManager.Ping("p1", H3, BLUE, 0L, 1L, null)); // the ledger's team wins
        manager.tell(new HexManager.PlayerJoined("p2", RED));
        manager.tell(new HexManager.Ping("p2", H3, null, null, 1L, null));
        assertThat(live(manager, H3)).hasValueSatisfying(h ->
                assertThat(h.presence()).containsEntry(GREEN, 1).containsEntry(RED, 1).containsEntry(BLUE, 0));

        manager.tell(new HexManager.PlayerSanctioned("p2", 1));
        assertThat(live(manager, H3)).hasValueSatisfying(h -> assertThat(h.presence()).containsEntry(RED, 0));
    }

    @Test
    void aPlayerFasterThanTwentyKmhStopsCounting() {
        EngineMetrics metrics = new EngineMetrics();
        ActorRef<HexManager.Command> manager = manager("speed", kit.createTestProbe(), metrics);
        manager.tell(new HexManager.Ping("p1", H3, RED, 0L, 1L, 4.0));
        assertThat(live(manager, H3)).hasValueSatisfying(h -> assertThat(h.presence()).containsEntry(RED, 1));
        manager.tell(new HexManager.Ping("p1", H3, RED, 0L, 2L, 32.0)); // on a tram
        assertThat(live(manager, H3)).hasValueSatisfying(h -> assertThat(h.presence()).containsEntry(RED, 0));
        manager.tell(new HexManager.Ping("p1", H3, RED, 0L, 3L, 20.0)); // 20 km/h still counts
        assertThat(live(manager, H3)).hasValueSatisfying(h -> assertThat(h.presence()).containsEntry(RED, 1));
        assertThat(metrics.pingsTooFast.get()).isEqualTo(1);
    }

    @Test
    void theManagerMovesAPlayerBetweenHexesAndSeedsNewHexesWithTheKnownOwner() {
        TestProbe<Object> out = kit.createTestProbe();
        EngineMetrics metrics = new EngineMetrics();
        ActorRef<HexManager.Command> manager = kit.spawn(
                HexManager.create(RULES, TICK, new ProbeOutbound(out.ref()), CLOCK, metrics), "manager");
        String other = "891e1928ed3ffff";

        manager.tell(new HexManager.Owner(other, RED, 3));
        manager.tell(new HexManager.Owner(other, BLUE, 2)); // older: ignored
        manager.tell(new HexManager.Ping("pl_1", H3, BLUE, 0));
        manager.tell(new HexManager.Ping("pl_1", other, BLUE, 0));

        List<HexOutbound.HexProgress> progress = new ArrayList<>();
        for (int i = 0; i < 40 && progress.size() < 2; i++) {
            time.timePasses(TICK);
            Object m = poll(out);
            if (m instanceof HexOutbound.HexProgress p) progress.add(p);
        }
        assertThat(progress).extracting(p -> p.hex().h3()).containsExactlyInAnyOrder(H3, other);
        HexSnapshot first = progress.stream().filter(p -> p.hex().h3().equals(H3)).findFirst().orElseThrow().hex();
        HexSnapshot second = progress.stream().filter(p -> p.hex().h3().equals(other)).findFirst().orElseThrow().hex();
        assertThat(first.presence().values()).as("pl_1 left the first hex").containsOnly(0);
        assertThat(second.presence()).containsEntry(BLUE, 1);
        assertThat(second.owner()).isEqualTo(RED);
        assertThat(second.ownerVersion()).isEqualTo(3);
        assertThat(second.region()).isEqualTo(REGION);
        assertThat(metrics.activeHexes.get()).isEqualTo(2);
        assertThat(metrics.trackedPlayers.get()).isEqualTo(1);
    }
}
