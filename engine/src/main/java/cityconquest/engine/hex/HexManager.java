package cityconquest.engine.hex;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import cityconquest.engine.EngineMetrics;
import cityconquest.engine.H3Cells;
import cityconquest.engine.Team;
import org.apache.pekko.actor.typed.ActorRef;
import org.apache.pekko.actor.typed.Behavior;
import org.apache.pekko.actor.typed.MailboxSelector;
import org.apache.pekko.actor.typed.javadsl.AbstractBehavior;
import org.apache.pekko.actor.typed.javadsl.ActorContext;
import org.apache.pekko.actor.typed.javadsl.Behaviors;
import org.apache.pekko.actor.typed.javadsl.Receive;

/**
 * Routes positions and ledger facts to the hex actors (design §3.7: the engine is fed by pings, owners and events).
 *
 * <ul>
 *   <li>A position whose {@code deviceSeq} is not newer than the player's last one is dropped (§3.4, H5).</li>
 *   <li>The player's team comes from the ledger's {@code PlayerJoined}; else from the ping's interim {@code team}.
 *       A position with neither is dropped.</li>
 *   <li>A position faster than the speed lock does not count (§1: no captures above 20 km/h).</li>
 *   <li>{@code PlayerSanctioned} raises the player's sanction version and drops their presence (§3.4).</li>
 *   <li>A move to another hex sends {@link HexActor.Leave} to the old one.</li>
 *   <li>The newest owner record per hex is kept, so a new hex actor starts from it.</li>
 *   <li>{@code CaptureRejected} and {@code CaptureReverted} go to the hex they name, if it is active (§3.4 steps 3, 4).</li>
 *   <li>An idle hex is passivated (§3.2). While it stops, messages for it wait here; if a position is among them, a
 *       new actor for the hex gets them all once the old one has stopped. So a hex never has two actors.</li>
 * </ul>
 * Every hex actor is watched: one that stops for any reason leaves the map, and the next position starts a new one.
 */
public final class HexManager extends AbstractBehavior<HexManager.Command> {
    public static final String HEX_MAILBOX = "engine.hex-mailbox";

    public sealed interface Command
            permits Ping, Owner, PlayerJoined, PlayerSanctioned, CaptureRejected, CaptureReverted, GetLive, Idle,
            StillActive, HexStopped {}

    /**
     * A position from presence.pings.v1 with a resolution-9 cell. {@code team}, {@code sanctionVersion},
     * {@code deviceSeq}, {@code speedKmh} and {@code traceparent} (the record's header) are null when the record has
     * none.
     */
    public record Ping(String playerId, String h3, Team team, Long sanctionVersion, Long deviceSeq, Double speedKmh,
                       String traceparent) implements Command {
        public Ping(String playerId, String h3, Team team, Long sanctionVersion, Long deviceSeq, Double speedKmh) {
            this(playerId, h3, team, sanctionVersion, deviceSeq, speedKmh, null);
        }

        public Ping(String playerId, String h3, Team team, long sanctionVersion) {
            this(playerId, h3, team, sanctionVersion, null, null, null);
        }

        public Ping withTraceparent(String trace) {
            return new Ping(playerId, h3, team, sanctionVersion, deviceSeq, speedKmh, trace);
        }
    }

    /** A record from hex.owners.v1. */
    public record Owner(String h3, Team owner, long ownerVersion, boolean masked) implements Command {
        public Owner(String h3, Team owner, long ownerVersion) {
            this(h3, owner, ownerVersion, false);
        }
    }

    /** PlayerJoined on game.events.v1. */
    public record PlayerJoined(String playerId, Team team) implements Command {}

    /** PlayerSanctioned on game.events.v1. */
    public record PlayerSanctioned(String playerId, long sanctionVersion) implements Command {}

    /** CaptureRejected on game.events.v1. */
    public record CaptureRejected(String h3, String captureId, long currentOwnerVersion) implements Command {}

    /** CaptureReverted on game.events.v1. */
    public record CaptureReverted(String h3) implements Command {}

    /** The live state of a hex; empty when it has no actor. */
    public record GetLive(String h3, ActorRef<Optional<HexActor.Live>> replyTo) implements Command {}

    /** From a hex actor: it has been idle long enough to be passivated. */
    public record Idle(String h3, ActorRef<HexActor.Command> hex) implements Command {}

    /** From a hex actor asked to passivate: something arrived meanwhile, it carries on. */
    public record StillActive(String h3, ActorRef<HexActor.Command> hex) implements Command {}

    /** A watched hex actor stopped. */
    public record HexStopped(String h3, ActorRef<HexActor.Command> hex) implements Command {}

    private static final class Player {
        Team joinedTeam;
        long sanctionVersion;
        Long lastDeviceSeq;
        String hex;
    }

    private record Known(Team owner, long version, boolean masked) {}

    private final Rules rules;
    private final Duration tickInterval;
    private final int passivateAfterTicks;
    private final HexOutbound out;
    private final Clock clock;
    private final EngineMetrics metrics;
    private final Map<String, ActorRef<HexActor.Command>> hexes = new HashMap<>();
    /** Hexes asked to passivate, with what arrived for them since. */
    private final Map<String, List<HexActor.Command>> passivating = new HashMap<>();
    private final Map<String, Player> players = new HashMap<>();
    private final Map<String, Known> owners = new HashMap<>();
    private long incarnation;

    /** @param passivateAfter idle time before a hex actor stops (§3.2: 5 minutes); zero or less never */
    public static Behavior<Command> create(Rules rules, Duration tickInterval, Duration passivateAfter, HexOutbound out,
                                           Clock clock, EngineMetrics metrics) {
        return Behaviors.setup(ctx -> new HexManager(ctx, rules, tickInterval, passivateAfter, out, clock, metrics));
    }

    private HexManager(ActorContext<Command> ctx, Rules rules, Duration tickInterval, Duration passivateAfter,
                       HexOutbound out, Clock clock, EngineMetrics metrics) {
        super(ctx);
        this.rules = rules;
        this.tickInterval = tickInterval;
        this.passivateAfterTicks = ticks(passivateAfter, tickInterval);
        this.out = out;
        this.clock = clock;
        this.metrics = metrics;
    }

    /** Whole ticks in {@code span}, rounded up; 0 for none. */
    static int ticks(Duration span, Duration tickInterval) {
        if (span.isZero() || span.isNegative()) return 0;
        long t = (span.toNanos() + tickInterval.toNanos() - 1) / tickInterval.toNanos();
        return (int) Math.min(Integer.MAX_VALUE, t);
    }

    @Override
    public Receive<Command> createReceive() {
        return newReceiveBuilder()
                .onMessage(Ping.class, this::onPing)
                .onMessage(Owner.class, this::onOwner)
                .onMessage(PlayerJoined.class, j -> {
                    player(j.playerId()).joinedTeam = j.team();
                    return this;
                })
                .onMessage(PlayerSanctioned.class, this::onSanctioned)
                .onMessage(CaptureRejected.class, r -> {
                    routeIfActive(r.h3(), new HexActor.CaptureRejected(r.captureId(), r.currentOwnerVersion()));
                    return this;
                })
                .onMessage(CaptureReverted.class, r -> {
                    routeIfActive(r.h3(), HexActor.CaptureReverted.INSTANCE);
                    return this;
                })
                .onMessage(GetLive.class, g -> {
                    if (!routeIfActive(g.h3(), new HexActor.GetLive(g.replyTo()))) g.replyTo().tell(Optional.empty());
                    return this;
                })
                .onMessage(Idle.class, this::onIdle)
                .onMessage(StillActive.class, this::onStillActive)
                .onMessage(HexStopped.class, this::onHexStopped)
                .build();
    }

    private Behavior<Command> onPing(Ping p) {
        Player player = player(p.playerId());
        if (p.deviceSeq() != null) {
            if (player.lastDeviceSeq != null && p.deviceSeq() <= player.lastDeviceSeq) {
                metrics.pingsStale.incrementAndGet();
                return this;
            }
            player.lastDeviceSeq = p.deviceSeq();
        }
        Team team = player.joinedTeam != null ? player.joinedTeam : p.team();
        if (team == null) {
            metrics.pingsWithoutTeam.incrementAndGet();
            return this;
        }
        if (p.sanctionVersion() != null) player.sanctionVersion = Math.max(player.sanctionVersion, p.sanctionVersion());

        String previous = player.hex;
        player.hex = p.h3();
        if (previous != null && !previous.equals(p.h3())) routeIfActive(previous, new HexActor.Leave(p.playerId()));
        if (p.speedKmh() != null && p.speedKmh() > rules.speedLockKmh()) {
            metrics.pingsTooFast.incrementAndGet();
            routeIfActive(p.h3(), new HexActor.Leave(p.playerId()));
            return this;
        }
        route(p.h3(), new HexActor.Position(p.playerId(), team, player.sanctionVersion, p.traceparent()));
        return this;
    }

    private Behavior<Command> onSanctioned(PlayerSanctioned s) {
        Player player = player(s.playerId());
        if (s.sanctionVersion() <= player.sanctionVersion) return this;
        player.sanctionVersion = s.sanctionVersion();
        if (player.hex != null) routeIfActive(player.hex, new HexActor.Leave(s.playerId()));
        return this;
    }

    private Behavior<Command> onOwner(Owner o) {
        Known known = owners.get(o.h3());
        if (known != null && (known.version() > o.ownerVersion()
                || (known.version() == o.ownerVersion() && known.masked() == o.masked()))) {
            return this;
        }
        owners.put(o.h3(), new Known(o.owner(), o.ownerVersion(), o.masked()));
        routeIfActive(o.h3(), new HexActor.OwnerChanged(o.owner(), o.ownerVersion(), o.masked()));
        return this;
    }

    private Behavior<Command> onIdle(Idle i) {
        if (!i.hex().equals(hexes.get(i.h3())) || passivating.containsKey(i.h3())) return this;
        passivating.put(i.h3(), new ArrayList<>());
        // the mailbox is first in, first out for everything but a newer position of a queued player, which takes the
        // older one's place: every position routed so far is handled before Passivate
        i.hex().tell(HexActor.Passivate.INSTANCE);
        return this;
    }

    private Behavior<Command> onStillActive(StillActive s) {
        if (!s.hex().equals(hexes.get(s.h3()))) return this;
        List<HexActor.Command> waiting = passivating.remove(s.h3());
        if (waiting != null) waiting.forEach(s.hex()::tell);
        return this;
    }

    private Behavior<Command> onHexStopped(HexStopped t) {
        if (!t.hex().equals(hexes.get(t.h3()))) return this;
        hexes.remove(t.h3());
        metrics.activeHexes.set(hexes.size());
        List<HexActor.Command> waiting = passivating.remove(t.h3());
        if (waiting == null) {
            metrics.hexesStoppedUnexpectedly.incrementAndGet(); // a crash, not a passivation
            return this;
        }
        metrics.hexesPassivated.incrementAndGet();
        if (waiting.stream().anyMatch(c -> c instanceof HexActor.Position)) {
            ActorRef<HexActor.Command> fresh = spawn(t.h3());
            waiting.forEach(fresh::tell);
        } else {
            // nobody arrived: the other messages concern a hex with nothing in it
            for (HexActor.Command c : waiting) {
                if (c instanceof HexActor.GetLive g) g.replyTo().tell(Optional.empty());
            }
        }
        return this;
    }

    /** Delivers to the hex's actor, starting one if needed, or holds it while the hex passivates. */
    private void route(String h3, HexActor.Command command) {
        List<HexActor.Command> waiting = passivating.get(h3);
        if (waiting != null) {
            waiting.add(command);
            return;
        }
        ActorRef<HexActor.Command> actor = hexes.get(h3);
        if (actor == null) actor = spawn(h3);
        actor.tell(command);
    }

    /** Like {@link #route} for a hex that has an actor; returns false, delivering nothing, for one that has none. */
    private boolean routeIfActive(String h3, HexActor.Command command) {
        if (!hexes.containsKey(h3)) return false;
        route(h3, command);
        return true;
    }

    private Player player(String id) {
        Player p = players.computeIfAbsent(id, k -> new Player());
        metrics.trackedPlayers.set(players.size());
        return p;
    }

    private ActorRef<HexActor.Command> spawn(String h3) {
        Known known = owners.getOrDefault(h3, new Known(null, 0, false));
        // a new name per actor: the old one's name may not be free yet when a passivated hex comes back
        ActorRef<HexActor.Command> actor = getContext().spawn(
                HexActor.create(h3, H3Cells.region(h3), known.owner(), known.version(), known.masked(), rules,
                        tickInterval, out, clock, metrics, passivateAfterTicks, getContext().getSelf()),
                "hex-" + h3 + "-" + (++incarnation), MailboxSelector.fromConfig(HEX_MAILBOX));
        getContext().watchWith(actor, new HexStopped(h3, actor));
        hexes.put(h3, actor);
        metrics.activeHexes.set(hexes.size());
        return actor;
    }
}
