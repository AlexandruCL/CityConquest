package cityconquest.engine.hex;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.function.LongConsumer;

import cityconquest.engine.Team;
import org.apache.pekko.actor.typed.ActorRef;
import org.apache.pekko.actor.typed.Behavior;
import org.apache.pekko.actor.typed.javadsl.AbstractBehavior;
import org.apache.pekko.actor.typed.javadsl.ActorContext;
import org.apache.pekko.actor.typed.javadsl.Behaviors;
import org.apache.pekko.actor.typed.javadsl.Receive;

/**
 * One actor per active resolution-9 hex (design §3.2). It applies positions as they come and runs
 * {@link HexState#tick()} on an actor timer. After each tick it publishes the hex to hex.progress.v1 when it changed,
 * and a capture to game.commands.v1 when one completes. Spawn it with the {@link LatestPositionMailbox}.
 */
public final class HexActor extends AbstractBehavior<HexActor.Command> {

    public sealed interface Command permits Position, Leave, OwnerChanged, Tick, GetSnapshot, GetLive {}

    /** The player's newest position is in this hex. */
    public record Position(String playerId, Team team, long sanctionVersion) implements Command, PlayerKeyed {
        @Override
        public String playerKey() {
            return playerId;
        }
    }

    /** The player no longer counts here: moved away, faster than the speed lock, or sanctioned. */
    public record Leave(String playerId) implements Command, PlayerKeyed {
        @Override
        public String playerKey() {
            return playerId;
        }
    }

    /** The ledger's owner record for this hex. */
    public record OwnerChanged(Team owner, long ownerVersion, boolean masked) implements Command {}

    public enum Tick implements Command { INSTANCE }

    public record GetSnapshot(ActorRef<HexSnapshot> replyTo) implements Command {}

    /** For GET /v1/hexes/{h3}/live. */
    public record GetLive(ActorRef<Optional<HexSnapshot>> replyTo) implements Command {}

    private final HexState state;
    private final HexOutbound out;
    private final Clock clock;
    private final LongConsumer tickNanos;
    private HexSnapshot published;
    private long lastVersion;

    public static Behavior<Command> create(String h3, String region, Team owner, long ownerVersion, boolean masked,
                                           Rules rules, Duration tickInterval, HexOutbound out, Clock clock,
                                           LongConsumer tickNanos) {
        return Behaviors.setup(ctx -> Behaviors.withTimers(timers -> {
            timers.startTimerWithFixedDelay(Tick.INSTANCE, tickInterval);
            return new HexActor(ctx, new HexState(h3, region, owner, ownerVersion, masked, rules), out, clock, tickNanos);
        }));
    }

    private HexActor(ActorContext<Command> ctx, HexState state, HexOutbound out, Clock clock, LongConsumer tickNanos) {
        super(ctx);
        this.state = state;
        this.out = out;
        this.clock = clock;
        this.tickNanos = tickNanos;
    }

    @Override
    public Receive<Command> createReceive() {
        return newReceiveBuilder()
                .onMessage(Position.class, p -> {
                    state.position(p.playerId(), p.team(), p.sanctionVersion());
                    return this;
                })
                .onMessage(Leave.class, l -> {
                    state.leave(l.playerId());
                    return this;
                })
                .onMessage(OwnerChanged.class, o -> {
                    state.owner(o.owner(), o.ownerVersion(), o.masked());
                    return this;
                })
                .onMessageEquals(Tick.INSTANCE, this::onTick)
                .onMessage(GetSnapshot.class, g -> {
                    g.replyTo().tell(state.snapshot());
                    return this;
                })
                .onMessage(GetLive.class, g -> {
                    g.replyTo().tell(Optional.of(state.snapshot()));
                    return this;
                })
                .build();
    }

    private Behavior<Command> onTick() {
        long started = System.nanoTime();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        state.tick().ifPresent(capture -> out.capture(new HexOutbound.CaptureCompleted(capture, now.toString())));
        HexSnapshot snapshot = state.snapshot();
        if (!snapshot.equals(published)) {
            // epoch milliseconds keep the version rising across engine restarts (arena-query keeps the highest)
            long version = Math.max(lastVersion + 1, now.toEpochMilli());
            out.progress(new HexOutbound.HexProgress(snapshot, version, now.toString()));
            published = snapshot;
            lastVersion = version;
        }
        tickNanos.accept(System.nanoTime() - started);
        return this;
    }
}
