package cityconquest.engine.hex;

import static cityconquest.engine.Team.BLUE;
import static cityconquest.engine.Team.RED;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;

import cityconquest.engine.EngineMetrics;
import com.typesafe.config.ConfigFactory;
import org.apache.pekko.actor.testkit.typed.javadsl.ActorTestKit;
import org.apache.pekko.actor.testkit.typed.javadsl.TestProbe;
import org.apache.pekko.actor.typed.ActorRef;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * W1's Week 4 ask: suspended, held and deleted players do not count as presence, so a hex does not look contested by
 * players who cannot capture; and the ledger's answers are counted, with double captures (§3.6 headline test).
 */
class BarredPlayersTest {
    static final String H3 = "891e1928ecfffff";
    static final Instant T0 = Instant.parse("2026-12-11T10:00:00Z");
    static ActorTestKit kit;

    /** A clock the test moves. */
    static final class MovableClock extends Clock {
        volatile Instant now = T0;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @BeforeAll
    static void start() {
        kit = ActorTestKit.create(ConfigFactory.load());
    }

    @AfterAll
    static void stop() {
        kit.shutdownTestKit();
    }

    ActorRef<HexManager.Command> manager(String name, MovableClock clock, EngineMetrics metrics) {
        TestProbe<Object> out = kit.createTestProbe();
        return kit.spawn(HexManager.create(HexActorTest.RULES, Duration.ofDays(1), Duration.ZERO,
                new ProbeOutbound(out.ref()), clock, metrics), name);
    }

    static Optional<HexSnapshot> live(ActorRef<HexManager.Command> manager) {
        TestProbe<Optional<HexActor.Live>> reply = kit.createTestProbe();
        manager.tell(new HexManager.GetLive(H3, reply.ref()));
        return reply.receiveMessage().map(HexActor.Live::hex);
    }

    static int present(ActorRef<HexManager.Command> manager, cityconquest.engine.Team team) {
        return live(manager).map(h -> h.presence().getOrDefault(team, 0)).orElse(0);
    }

    @Test
    void aSuspendedPlayerDoesNotCountUntilTheSuspensionEnds() {
        MovableClock clock = new MovableClock();
        EngineMetrics metrics = new EngineMetrics();
        ActorRef<HexManager.Command> m = manager("suspended", clock, metrics);
        m.tell(new HexManager.PlayerJoined("p1", RED));
        m.tell(new HexManager.PlayerJoined("p2", BLUE));
        m.tell(new HexManager.Ping("p1", H3, null, null, 1L, 4.0));
        m.tell(new HexManager.Ping("p2", H3, null, null, 1L, 4.0));
        assertThat(present(m, RED)).isEqualTo(1);

        m.tell(new HexManager.PlayerSanctioned("p1", 1, T0.plus(Duration.ofHours(24))));
        assertThat(present(m, RED)).as("presence dropped at once").isZero();
        m.tell(new HexManager.Ping("p1", H3, null, null, 2L, 4.0));
        assertThat(present(m, RED)).as("positions while suspended").isZero();
        assertThat(present(m, BLUE)).isEqualTo(1);
        assertThat(metrics.pingsBarred.get()).isEqualTo(1);

        clock.now = T0.plus(Duration.ofHours(24)); // endsAt is exclusive, as in the ledger
        m.tell(new HexManager.Ping("p1", H3, null, null, 3L, 4.0));
        assertThat(present(m, RED)).isEqualTo(1);
    }

    @Test
    void aWarningOnlyDropsThePresenceUntilTheNextPosition() {
        MovableClock clock = new MovableClock();
        EngineMetrics metrics = new EngineMetrics();
        ActorRef<HexManager.Command> m = manager("warned", clock, metrics);
        m.tell(new HexManager.Ping("p1", H3, RED, null, 1L, 4.0));
        m.tell(new HexManager.PlayerSanctioned("p1", 1, null));
        assertThat(present(m, RED)).isZero();
        m.tell(new HexManager.Ping("p1", H3, RED, null, 2L, 4.0));
        assertThat(present(m, RED)).isEqualTo(1);
        assertThat(metrics.pingsBarred.get()).isZero();
    }

    @Test
    void aSuspensionCountsEvenWhenAPingAlreadyCarriedItsVersion() {
        MovableClock clock = new MovableClock();
        ActorRef<HexManager.Command> m = manager("interim-version", clock, new EngineMetrics());
        m.tell(new HexManager.Ping("p1", H3, RED, 1L, 1L, 4.0)); // the gateway's interim sanctionVersion came first
        m.tell(new HexManager.PlayerSanctioned("p1", 1, T0.plus(Duration.ofDays(7))));
        assertThat(present(m, RED)).isZero();
        m.tell(new HexManager.Ping("p1", H3, RED, 1L, 2L, 4.0));
        assertThat(present(m, RED)).isZero();
    }

    @Test
    void aDeletedPlayerNeverCountsAgain() {
        MovableClock clock = new MovableClock();
        EngineMetrics metrics = new EngineMetrics();
        ActorRef<HexManager.Command> m = manager("deleted", clock, metrics);
        m.tell(new HexManager.Ping("p1", H3, RED, null, 1L, 4.0));
        m.tell(new HexManager.PlayerDeleted("p1", 1));
        assertThat(present(m, RED)).isZero();
        clock.now = T0.plus(Duration.ofDays(400));
        m.tell(new HexManager.Ping("p1", H3, RED, null, 2L, 4.0));
        assertThat(present(m, RED)).isZero();
        assertThat(metrics.pingsBarred.get()).isEqualTo(1);
    }

    @Test
    void aHeldPlayerDoesNotCountUntilTheHoldEndsOrIsReleased() {
        MovableClock clock = new MovableClock();
        ActorRef<HexManager.Command> m = manager("held", clock, new EngineMetrics());
        m.tell(new HexManager.Ping("p1", H3, RED, null, 1L, 4.0));
        m.tell(new HexManager.Ping("p2", H3, RED, null, 1L, 4.0));
        m.tell(new HexManager.CaptureHold("p1", "prop_a", T0.plus(Duration.ofMinutes(10))));
        m.tell(new HexManager.CaptureHold("p2", "prop_b", T0.plus(Duration.ofMinutes(10))));
        assertThat(present(m, RED)).isZero();

        m.tell(new HexManager.CaptureHoldReleased("p2", "prop_b")); // a moderator ends p2's hold early
        m.tell(new HexManager.Ping("p1", H3, RED, null, 2L, 4.0));
        m.tell(new HexManager.Ping("p2", H3, RED, null, 2L, 4.0));
        assertThat(present(m, RED)).isEqualTo(1);

        clock.now = T0.plus(Duration.ofMinutes(10));
        m.tell(new HexManager.Ping("p1", H3, RED, null, 3L, 4.0));
        assertThat(present(m, RED)).isEqualTo(2);
    }

    @Test
    void theLedgersAnswersAreCountedOnceAndADoubleCaptureIsFound() {
        EngineMetrics metrics = new EngineMetrics();
        ActorRef<HexManager.Command> m = manager("audit", new MovableClock(), metrics);
        m.tell(new HexManager.HexCaptured(H3, 1, "cap-" + H3 + "-0-RED"));
        m.tell(new HexManager.HexCaptured(H3, 1, "cap-" + H3 + "-0-RED")); // delivered again: same capture
        m.tell(new HexManager.HexCaptured(H3, 2, "cap-" + H3 + "-1-BLUE"));
        m.tell(new HexManager.CaptureRejected(H3, "cap-" + H3 + "-1-GREEN", 2));
        m.tell(new HexManager.CaptureRejected(H3, "cap-" + H3 + "-1-GREEN", 2));
        m.tell(new HexManager.CaptureReverted(H3, "cap-" + H3 + "-1-BLUE"));
        live(m); // everything before has been handled
        assertThat(metrics.capturesAccepted.get()).isEqualTo(2);
        assertThat(metrics.capturesRejected.get()).isEqualTo(1);
        assertThat(metrics.capturesReverted.get()).isEqualTo(1);
        assertThat(metrics.doubleCaptures.get()).isZero();

        m.tell(new HexManager.HexCaptured(H3, 2, "cap-" + H3 + "-1-GREEN")); // owner version 2 a second time
        m.tell(new HexManager.HexCaptured(H3, 3, "cap-" + H3 + "-0-RED"));   // a capture accepted a second time
        live(m);
        assertThat(metrics.doubleCaptures.get()).isEqualTo(2);
        assertThat(metrics.prometheus()).contains("\ndouble_capture_total 2\n")
                .contains("zone_engine_captures_total{outcome=\"accepted\"} 4\n");
    }
}
