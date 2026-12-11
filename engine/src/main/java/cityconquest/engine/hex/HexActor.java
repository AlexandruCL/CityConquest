package cityconquest.engine.hex;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Optional;

import cityconquest.engine.Team;
import cityconquest.engine.Trace;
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
 *
 * <p>Passivation (§3.2: "idle hexes passivated after 5 min"): after {@code passivateAfterTicks} idle ticks in a row
 * the hex tells its manager {@link HexManager.Idle}. The manager answers {@link Passivate}, which comes after every
 * position the manager routed before it. If the hex is still idle then, it stops; otherwise it answers
 * {@link HexManager.StillActive} and carries on.
 */
public final class HexActor extends AbstractBehavior<HexActor.Command> {

    public sealed interface Command
            permits Position, Leave, OwnerChanged, CaptureRejected, CaptureReverted, Tick, Passivate, GetSnapshot, GetLive {}

    /** The player's newest position is in this hex; {@code traceparent} is its ping's, or null. */
    public record Position(String playerId, Team team, long sanctionVersion, String traceparent)
            implements Command, PlayerKeyed {
        public Position(String playerId, Team team, long sanctionVersion) {
            this(playerId, team, sanctionVersion, null);
        }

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

    /** The ledger refused a capture of this hex as stale (§3.4 step 3). */
    public record CaptureRejected(String captureId, long currentOwnerVersion) implements Command {}

    /** The ledger reverted a capture of this hex (§3.4 step 4). */
    public enum CaptureReverted implements Command { INSTANCE }

    public enum Tick implements Command { INSTANCE }

    /** From the manager, after this hex reported itself idle: stop if still idle. */
    public enum Passivate implements Command { INSTANCE }

    public record GetSnapshot(ActorRef<HexSnapshot> replyTo) implements Command {}

    /** For GET /v1/hexes/{h3}/live. */
    public record GetLive(ActorRef<Optional<Live>> replyTo) implements Command {}

    /** A hex's live state and the p99 of its own recent tick durations (H6: "tick duration p99 of the hot hex"). */
    public record Live(HexSnapshot hex, double tickP99Ms, long ticks) {}

    /** What a hex reports besides its Kafka output; the engine's metrics in the service. Called on the actor's thread. */
    @FunctionalInterface
    public interface Listener {
        /** One tick took this long. */
        void onTick(long nanos);

        /** One tick of hex {@code h3}, with {@code present} players in it, took this long. */
        default void onTick(String h3, int present, long nanos) {
            onTick(nanos);
        }

        /** A CaptureRejected matched the pending capture; the hex waits for the ledger's owner record. */
        default void onResync() {}

        /** A CaptureReverted cleared the progress. */
        default void onReset() {}
    }

    private final String h3;
    private final HexState state;
    private final HexOutbound out;
    private final Clock clock;
    private final Listener listener;
    private final int passivateAfterTicks;
    private final ActorRef<HexManager.Command> manager;
    private HexSnapshot published;
    private long lastVersion;
    private int idleTicks;
    /** Per team, the traceparent of its newest position here: a capture continues the capturing team's trace. */
    private final EnumMap<Team, String> lastTrace = new EnumMap<>(Team.class);
    /** This hex's last {@link #TICK_WINDOW} tick durations. */
    private final long[] tickNanos = new long[TICK_WINDOW];
    private long ticks;

    static final int TICK_WINDOW = 512;

    /**
     * @param passivateAfterTicks idle ticks in a row before the hex asks {@code manager} to passivate it; 0 never
     * @param manager             the parent {@link HexManager}; null for a hex that never passivates
     */
    public static Behavior<Command> create(String h3, String region, Team owner, long ownerVersion, boolean masked,
                                           Rules rules, Duration tickInterval, HexOutbound out, Clock clock,
                                           Listener listener, int passivateAfterTicks,
                                           ActorRef<HexManager.Command> manager) {
        return Behaviors.setup(ctx -> Behaviors.withTimers(timers -> {
            timers.startTimerWithFixedDelay(Tick.INSTANCE, tickInterval);
            return new HexActor(ctx, h3, new HexState(h3, region, owner, ownerVersion, masked, rules), out, clock,
                    listener, passivateAfterTicks, manager);
        }));
    }

    /** A hex that never passivates. */
    public static Behavior<Command> create(String h3, String region, Team owner, long ownerVersion, boolean masked,
                                           Rules rules, Duration tickInterval, HexOutbound out, Clock clock,
                                           Listener listener) {
        return create(h3, region, owner, ownerVersion, masked, rules, tickInterval, out, clock, listener, 0, null);
    }

    private HexActor(ActorContext<Command> ctx, String h3, HexState state, HexOutbound out, Clock clock,
                     Listener listener, int passivateAfterTicks, ActorRef<HexManager.Command> manager) {
        super(ctx);
        this.h3 = h3;
        this.state = state;
        this.out = out;
        this.clock = clock;
        this.listener = listener;
        this.passivateAfterTicks = manager == null ? 0 : Math.max(0, passivateAfterTicks);
        this.manager = manager;
    }

    @Override
    public Receive<Command> createReceive() {
        return newReceiveBuilder()
                .onMessage(Position.class, p -> {
                    state.position(p.playerId(), p.team(), p.sanctionVersion());
                    if (p.traceparent() != null) lastTrace.put(p.team(), p.traceparent());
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
                .onMessage(CaptureRejected.class, r -> {
                    if (state.rejected(r.captureId(), r.currentOwnerVersion())) listener.onResync();
                    return this;
                })
                .onMessageEquals(CaptureReverted.INSTANCE, () -> {
                    if (state.reverted()) listener.onReset();
                    return this;
                })
                .onMessageEquals(Tick.INSTANCE, this::onTick)
                .onMessageEquals(Passivate.INSTANCE, this::onPassivate)
                .onMessage(GetSnapshot.class, g -> {
                    g.replyTo().tell(state.snapshot());
                    return this;
                })
                .onMessage(GetLive.class, g -> {
                    g.replyTo().tell(Optional.of(new Live(state.snapshot(), tickP99Ms(), ticks)));
                    return this;
                })
                .build();
    }

    private Behavior<Command> onTick() {
        long started = System.nanoTime();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        state.tick().ifPresent(capture -> out.capture(
                new HexOutbound.CaptureCompleted(capture, now.toString(), Trace.child(lastTrace.get(capture.toTeam())))));
        HexSnapshot snapshot = state.snapshot();
        if (!snapshot.equals(published)) {
            // epoch milliseconds keep the version rising across engine restarts (arena-query keeps the highest)
            long version = Math.max(lastVersion + 1, now.toEpochMilli());
            out.progress(new HexOutbound.HexProgress(snapshot, version, now.toString()));
            published = snapshot;
            lastVersion = version;
        }
        long took = System.nanoTime() - started;
        tickNanos[(int) (ticks++ % TICK_WINDOW)] = took;
        int present = 0;
        for (int n : snapshot.presence().values()) present += n;
        listener.onTick(h3, present, took);

        if (passivateAfterTicks > 0) {
            idleTicks = state.idle() ? idleTicks + 1 : 0;
            if (idleTicks == passivateAfterTicks) manager.tell(new HexManager.Idle(h3, getContext().getSelf()));
        }
        return this;
    }

    /** p99 of this hex's recent tick durations in milliseconds; 0 before its first tick. */
    private double tickP99Ms() {
        int size = (int) Math.min(ticks, TICK_WINDOW);
        if (size == 0) return 0;
        long[] copy = Arrays.copyOf(tickNanos, size);
        Arrays.sort(copy);
        return copy[Math.max(0, (int) Math.ceil(size * 0.99) - 1)] / 1_000_000.0;
    }

    private Behavior<Command> onPassivate() {
        if (state.idle()) return Behaviors.stopped();
        idleTicks = 0;
        manager.tell(new HexManager.StillActive(h3, getContext().getSelf()));
        return this;
    }
}
