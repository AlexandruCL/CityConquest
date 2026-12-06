package cityconquest.engine.hex;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

import cityconquest.engine.EngineMetrics;
import cityconquest.engine.Team;
import org.apache.pekko.actor.ActorSelection;
import org.apache.pekko.actor.testkit.typed.javadsl.ActorTestKit;
import org.apache.pekko.actor.testkit.typed.javadsl.TestProbe;
import org.apache.pekko.actor.typed.ActorRef;
import org.apache.pekko.actor.typed.javadsl.Adapter;

/**
 * A {@link HexManager} with its real hex actors and mailbox, played tick by tick, with a model of
 * game-ledger (§3.4) answering the captures: a {@code commandId} it has seen is ignored; a capture of the hex's
 * current {@code owner_version} is accepted and its owner record comes on hex.owners.v1 {@code ledgerDelay} ticks
 * later; any other capture is rejected as stale. Everything the hexes publish is kept, in order.
 *
 * <p>The hexes' own timers are set to a day, and each {@link #tick()} sends {@link HexActor.Tick} to every hex actor
 * of the manager. (Pekko's manual time sleeps 100 ms on every step, which 500 runs of H1 cannot afford.)
 */
final class EngineHarness implements AutoCloseable {
    static final Duration TIMER = Duration.ofDays(1);
    static final Rules RULES = new Rules(10, 25, 2, 10, 15);
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-06T10:00:00.000Z"), ZoneOffset.UTC);

    record LedgerHex(Team owner, long version) {}

    record Accepted(String h3, String commandId, long seenOwnerVersion, Team toTeam) {}

    private record Delivery(long atTick, HexManager.Command message) {}

    private final ActorTestKit kit;
    private final ActorSelection allHexes;
    final EngineMetrics metrics = new EngineMetrics();
    final ActorRef<HexManager.Command> manager;
    /** What the hexes published, in order (the outbound is called on the hex's thread inside its tick). */
    private final ConcurrentLinkedQueue<Object> outbound = new ConcurrentLinkedQueue<>();
    final List<Object> published = new ArrayList<>();
    final Map<String, LedgerHex> ledger = new HashMap<>();
    final Set<String> processed = new HashSet<>();
    final List<Accepted> accepted = new ArrayList<>();
    final List<HexOutbound.CaptureCompleted> sent = new ArrayList<>();
    private final ArrayDeque<Delivery> toEngine = new ArrayDeque<>();
    private final Set<String> touched = new HashSet<>();
    int ledgerDelay;
    long tick;

    EngineHarness(ActorTestKit kit, String name) {
        this.kit = kit;
        HexOutbound out = new HexOutbound() {
            @Override
            public void progress(HexProgress progress) {
                outbound.add(progress);
            }

            @Override
            public void capture(CaptureCompleted capture) {
                outbound.add(capture);
            }
        };
        manager = kit.spawn(HexManager.create(RULES, TIMER, Duration.ZERO, out, CLOCK, metrics), name);
        allHexes = Adapter.toClassic(kit.system()).actorSelection(manager.path().child("*"));
    }

    void ping(String playerId, String h3, long deviceSeq) {
        manager.tell(new HexManager.Ping(playerId, h3, null, null, deviceSeq, 4.0));
        touched.add(h3);
    }

    void join(String playerId, Team team) {
        manager.tell(new HexManager.PlayerJoined(playerId, team));
    }

    /**
     * One tick: the ledger's answers that are due reach the engine, everything sent so far is handled, every hex
     * ticks once, and the captures the hexes sent go to the ledger.
     */
    void tick() {
        tick++;
        while (!toEngine.isEmpty() && toEngine.peekFirst().atTick() <= tick) manager.tell(toEngine.pollFirst().message());
        Map<String, Long> before = new HashMap<>();
        for (String h3 : touched) liveState(h3).ifPresent(l -> before.put(h3, l.ticks()));
        allHexes.tell(HexActor.Tick.INSTANCE, org.apache.pekko.actor.ActorRef.noSender());
        for (Map.Entry<String, Long> e : before.entrySet()) {
            // wait until the hex has handled its tick
            while (liveState(e.getKey()).map(HexActor.Live::ticks).orElse(Long.MAX_VALUE) <= e.getValue()) Thread.onSpinWait();
        }
        for (Object m = outbound.poll(); m != null; m = outbound.poll()) {
            published.add(m);
            if (m instanceof HexOutbound.CaptureCompleted c) {
                sent.add(c);
                ledger(c.capture());
            }
        }
    }

    Optional<HexSnapshot> live(String h3) {
        return liveState(h3).map(HexActor.Live::hex);
    }

    /** Through the manager: handled after everything sent to it, and to the hex, before. */
    private Optional<HexActor.Live> liveState(String h3) {
        TestProbe<Optional<HexActor.Live>> reply = kit.createTestProbe();
        manager.tell(new HexManager.GetLive(h3, reply.ref()));
        return reply.receiveMessage(Duration.ofSeconds(5));
    }

    private void ledger(Capture c) {
        if (!processed.add(c.commandId())) return; // processed_command
        LedgerHex hex = ledger.getOrDefault(c.h3(), new LedgerHex(null, 0));
        if (c.seenOwnerVersion() == hex.version()) {
            LedgerHex next = new LedgerHex(c.toTeam(), hex.version() + 1);
            ledger.put(c.h3(), next);
            accepted.add(new Accepted(c.h3(), c.commandId(), c.seenOwnerVersion(), c.toTeam()));
            toEngine.add(new Delivery(tick + ledgerDelay, new HexManager.Owner(c.h3(), next.owner(), next.version())));
        } else {
            toEngine.add(new Delivery(tick + ledgerDelay,
                    new HexManager.CaptureRejected(c.h3(), c.commandId(), hex.version())));
        }
    }

    /** The hex.progress.v1 records, without the version stamp, which counts publishes. */
    List<HexSnapshot> progress() {
        return published.stream().filter(m -> m instanceof HexOutbound.HexProgress)
                .map(m -> ((HexOutbound.HexProgress) m).hex()).toList();
    }

    @Override
    public void close() {
        kit.stop(manager);
    }
}
