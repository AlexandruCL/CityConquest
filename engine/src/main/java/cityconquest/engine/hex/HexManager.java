package cityconquest.engine.hex;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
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
 *   <li>The player's team comes from the ledger's {@code PlayerJoined}; until W1 emits it, from the ping's
 *       {@code team}. A position with neither is dropped.</li>
 *   <li>A position faster than the speed lock does not count (§1: no captures above 20 km/h).</li>
 *   <li>{@code PlayerSanctioned} raises the player's sanction version and drops their presence (§3.4).</li>
 *   <li>A move to another hex sends {@link HexActor.Leave} to the old one.</li>
 *   <li>The newest owner record per hex is kept, so a new hex actor starts from it.</li>
 * </ul>
 * Week 1: hex actors live until the engine stops. Passivation after 5 idle minutes is Week 2.
 */
public final class HexManager extends AbstractBehavior<HexManager.Command> {
    public static final String HEX_MAILBOX = "engine.hex-mailbox";

    public sealed interface Command permits Ping, Owner, PlayerJoined, PlayerSanctioned, GetLive {}

    /**
     * A position from presence.pings.v1 with a resolution-9 cell. {@code team}, {@code sanctionVersion},
     * {@code deviceSeq} and {@code speedKmh} are null when the record has none.
     */
    public record Ping(String playerId, String h3, Team team, Long sanctionVersion, Long deviceSeq, Double speedKmh)
            implements Command {
        public Ping(String playerId, String h3, Team team, long sanctionVersion) {
            this(playerId, h3, team, sanctionVersion, null, null);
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

    /** The live state of a hex; empty when it has no actor. */
    public record GetLive(String h3, ActorRef<Optional<HexSnapshot>> replyTo) implements Command {}

    private static final class Player {
        Team joinedTeam;
        long sanctionVersion;
        Long lastDeviceSeq;
        String hex;
    }

    private record Known(Team owner, long version, boolean masked) {}

    private final Rules rules;
    private final Duration tickInterval;
    private final HexOutbound out;
    private final Clock clock;
    private final EngineMetrics metrics;
    private final Map<String, ActorRef<HexActor.Command>> hexes = new HashMap<>();
    private final Map<String, Player> players = new HashMap<>();
    private final Map<String, Known> owners = new HashMap<>();

    public static Behavior<Command> create(Rules rules, Duration tickInterval, HexOutbound out, Clock clock,
                                           EngineMetrics metrics) {
        return Behaviors.setup(ctx -> new HexManager(ctx, rules, tickInterval, out, clock, metrics));
    }

    private HexManager(ActorContext<Command> ctx, Rules rules, Duration tickInterval, HexOutbound out, Clock clock,
                       EngineMetrics metrics) {
        super(ctx);
        this.rules = rules;
        this.tickInterval = tickInterval;
        this.out = out;
        this.clock = clock;
        this.metrics = metrics;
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
                .onMessage(GetLive.class, g -> {
                    ActorRef<HexActor.Command> actor = hexes.get(g.h3());
                    if (actor == null) g.replyTo().tell(Optional.empty());
                    else actor.tell(new HexActor.GetLive(g.replyTo()));
                    return this;
                })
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
        if (previous != null && !previous.equals(p.h3())) {
            ActorRef<HexActor.Command> old = hexes.get(previous);
            if (old != null) old.tell(new HexActor.Leave(p.playerId()));
        }
        if (p.speedKmh() != null && p.speedKmh() > rules.speedLockKmh()) {
            metrics.pingsTooFast.incrementAndGet();
            ActorRef<HexActor.Command> here = hexes.get(p.h3());
            if (here != null) here.tell(new HexActor.Leave(p.playerId()));
            return this;
        }
        hex(p.h3()).tell(new HexActor.Position(p.playerId(), team, player.sanctionVersion));
        return this;
    }

    private Behavior<Command> onSanctioned(PlayerSanctioned s) {
        Player player = player(s.playerId());
        if (s.sanctionVersion() <= player.sanctionVersion) return this;
        player.sanctionVersion = s.sanctionVersion();
        if (player.hex != null) {
            ActorRef<HexActor.Command> actor = hexes.get(player.hex);
            if (actor != null) actor.tell(new HexActor.Leave(s.playerId()));
        }
        return this;
    }

    private Behavior<Command> onOwner(Owner o) {
        Known known = owners.get(o.h3());
        if (known != null && (known.version() > o.ownerVersion()
                || (known.version() == o.ownerVersion() && known.masked() == o.masked()))) {
            return this;
        }
        owners.put(o.h3(), new Known(o.owner(), o.ownerVersion(), o.masked()));
        ActorRef<HexActor.Command> actor = hexes.get(o.h3());
        if (actor != null) actor.tell(new HexActor.OwnerChanged(o.owner(), o.ownerVersion(), o.masked()));
        return this;
    }

    private Player player(String id) {
        Player p = players.computeIfAbsent(id, k -> new Player());
        metrics.trackedPlayers.set(players.size());
        return p;
    }

    private ActorRef<HexActor.Command> hex(String h3) {
        ActorRef<HexActor.Command> actor = hexes.get(h3);
        if (actor != null) return actor;
        Known known = owners.getOrDefault(h3, new Known(null, 0, false));
        actor = getContext().spawn(
                HexActor.create(h3, H3Cells.region(h3), known.owner(), known.version(), known.masked(), rules,
                        tickInterval, out, clock, metrics::recordTick),
                "hex-" + h3, MailboxSelector.fromConfig(HEX_MAILBOX));
        hexes.put(h3, actor);
        metrics.activeHexes.set(hexes.size());
        return actor;
    }
}
