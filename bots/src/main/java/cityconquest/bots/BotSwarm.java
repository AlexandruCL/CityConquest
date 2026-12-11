package cityconquest.bots;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.uber.h3core.H3Core;
import tools.jackson.databind.json.JsonMapper;

/**
 * The bot swarm: one virtual thread per bot (design §3.2), each sending a position every {@code --interval-ms},
 * through the /play WebSocket or straight to presence.pings.v1. Who the bots are is the {@link Roster}; how each one
 * moves and what its phone reports is its {@link Behaviour}. With {@code --labels-file} it writes the ground-truth
 * labels ({@link Labels}). On /play a bot whose connection fails reconnects with the gateway's client policy
 * ({@link Reconnect}). Chaos mode sends duplicate positions, replays recent ones after a reconnect, and sends poison
 * messages. Prints one JSON line of counters when it ends.
 */
public final class BotSwarm {
    private final SwarmOptions options;
    private final H3Core h3;
    private final SwarmStats stats = new SwarmStats();
    private final LedgerJoin join;

    public BotSwarm(SwarmOptions options) throws IOException {
        this.options = options;
        this.h3 = H3Core.newInstance();
        this.join = options.join() ? new LedgerJoin(options.ledgerUrl(), stats.joinRetries) : null;
    }

    public static void main(String[] args) throws Exception {
        SwarmOptions options;
        try {
            options = SwarmOptions.parse(args, System.getenv());
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.exit(args.length > 0 && (args[0].equals("--help") || args[0].equals("-h")) ? 0 : 2);
            return;
        }
        SwarmStats stats = new BotSwarm(options).run();
        System.out.println(JsonMapper.builder().build().writeValueAsString(stats.snapshot()));
        System.exit(stats.connected.get() > 0 ? 0 : 1);
    }

    /** Runs all bots until the duration ends (or forever with 0) and returns the counters. */
    public SwarmStats run() throws Exception {
        String cell = options.hex() != null ? options.hex() : h3.latLngToCellAddress(options.lat(), options.lon(), 9);
        List<Roster.Member> roster = Roster.of(options);
        stats.cheaters.set(roster.stream().filter(m -> m.kind().cheating()).count());
        boolean night = options.scenario() == SwarmOptions.Scenario.NIGHT;
        List<OsmPaths.Way> streets = options.scenario() == SwarmOptions.Scenario.HEX ? List.of() : OsmPaths.bundled();
        List<OsmPaths.Way> trams = night ? OsmPaths.tram() : List.of();
        List<String> dorms = night ? OsmPaths.dormCells(h3, Roster.NIGHT_DOMINANCE_HEXES) : List.of();
        Random seeds = new Random(options.seed());
        Instant end = options.duration().isZero() ? Instant.MAX : Instant.now().plus(options.duration());
        System.err.printf("bot-swarm: %d bots (%d cheaters), %s, sink %s, target %s, until %s%s%n", options.bots(),
                stats.cheaters.get(), options.scenario(), options.sink(),
                options.scenario() == SwarmOptions.Scenario.HEX ? cell : streets.size() + " OSM ways",
                options.duration().isZero() ? "stopped" : end,
                options.labelsFile() == null ? "" : ", labels " + options.labelsFile());

        Labels labels = options.labelsFile() == null ? null : new Labels(options.labelsFile(), roster);
        Thread labelDays = null;
        if (labels != null) {
            labels.cover(today());
            labelDays = Thread.ofVirtual().name("labels").start(() -> {
                try {
                    while (true) {
                        Thread.sleep(Duration.ofSeconds(30));
                        labels.cover(today()); // a run across midnight gets the new UTC day's rows
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (IOException e) {
                    System.err.println("labels: " + e);
                }
            });
        }

        try (PositionSink sink = options.sink() == SwarmOptions.Sink.KAFKA
                ? new KafkaSink(options.kafka(), h3)
                : new WebSocketSink(options.wsUrl(), stats);
             ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Runnable> bots = new ArrayList<>();
            for (Roster.Member m : roster) {
                Random random = new Random(seeds.nextLong());
                bots.add(bot(m, behaviour(m, random, cell, streets, trams, dorms), random, sink, end));
            }
            bots.forEach(threads::submit);
            if (options.chaosPoisonPerMin() > 0) threads.submit(poison(sink, end));
        } finally {
            if (labelDays != null) labelDays.interrupt();
        }
        if (labels != null) labels.cover(today());
        return stats;
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    Behaviour behaviour(Roster.Member m, Random random, String cell, List<OsmPaths.Way> streets,
                        List<OsmPaths.Way> trams, List<String> dorms) {
        double accuracy = 4 + random.nextDouble() * 6;
        return switch (m.kind()) {
            case HONEST -> Behaviour.honest(base(m, random, cell, streets), accuracy, true);
            case TELEPORT_MOCK -> Behaviour.teleport(base(m, random, cell, streets), accuracy, random);
            case SPEED_SPOOF -> Behaviour.speedSpoof(fast(m, random, cell, streets), accuracy, random);
            case MOCK_FLAG -> Behaviour.mockFlag(base(m, random, cell, streets), accuracy);
            case TRANSIT_PASSENGER -> Behaviour.honest(
                    new PathWalk(trams.get(m.slot() % trams.size()).points(), kmh(25 + random.nextDouble() * 20),
                            random.nextDouble()),
                    6 + random.nextDouble() * 9, false);
            case OLD_TOWN_MULTIPATH -> Behaviour.multipath(walk(m, random, streets), random);
            case MIXED -> Behaviour.mixed(walk(m, random, streets), accuracy, random);
            case DOMINANCE -> Behaviour.honest(
                    new HexHover(h3, dorms.get(m.slot() / Roster.NIGHT_PER_DOMINANCE_HEX), random, 3), accuracy, true);
        };
    }

    /** The scenario's way of moving: hover in the cell (hex) or walk a street (walk, night). */
    private Movement base(Roster.Member m, Random random, String cell, List<OsmPaths.Way> streets) {
        return options.scenario() == SwarmOptions.Scenario.HEX ? new HexHover(h3, cell, random, 3) : walk(m, random, streets);
    }

    private static Movement walk(Roster.Member m, Random random, List<OsmPaths.Way> streets) {
        return new PathWalk(streets.get((m.index() - 1) % streets.size()).points(), 1.1 + random.nextDouble() * 0.6,
                random.nextDouble());
    }

    /** 25–40 km/h: along a street, or round a 60 m circle in the cell for the hex scenario. */
    private Movement fast(Roster.Member m, Random random, String cell, List<OsmPaths.Way> streets) {
        double speed = kmh(25 + random.nextDouble() * 15);
        if (options.scenario() != SwarmOptions.Scenario.HEX) {
            return new PathWalk(streets.get((m.index() - 1) % streets.size()).points(), speed, random.nextDouble());
        }
        LatLon centre = OsmPaths.centre(h3, cell);
        List<LatLon> circle = new ArrayList<>();
        for (int deg = 0; deg <= 360; deg += 15) circle.add(centre.move(deg, 60));
        return new PathWalk(circle, speed, random.nextDouble());
    }

    private static double kmh(double v) {
        return v / 3.6;
    }

    private Runnable bot(Roster.Member m, Behaviour behaviour, Random random, PositionSink sink, Instant end) {
        long intervalMs = options.interval().toMillis();
        // deviceSeq keeps rising across runs: the gateway and engine drop anything not newer (design §3.4, H5)
        long firstSeq = System.currentTimeMillis();
        boolean replays = !options.chaosReplay().isZero();
        // with --ramp-s, bot i of n arrives at i/n of the ramp (players do not all open the app in the same second)
        Duration arrival = options.ramp().multipliedBy(m.index() - 1).dividedBy(options.bots());
        return () -> {
            try {
                Thread.sleep(arrival);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (join != null) join(m.playerId(), m.team(), end, random);
            Reconnect policy = new Reconnect(random);
            PositionSink.Link link = null;
            try {
                link = connect(m.playerId(), m.team(), sink, policy, end);
                if (link == null) return;
                stats.connected.incrementAndGet();
                Thread.sleep(random.nextLong(intervalMs)); // spread the bots over one interval
                ArrayDeque<Frames.Fix> recent = new ArrayDeque<>();
                Instant nextReplay = Instant.now().plus(Duration.ofMillis(
                        random.nextLong(Math.max(1, options.chaosReplayEvery().toMillis())) + options.chaosReplay().toMillis()));
                long lastSteps = -1;
                for (long seq = firstSeq; Instant.now().isBefore(end); seq++) {
                    Behaviour.Report r = behaviour.next(intervalMs / 1000.0);
                    // steps since the previous position, as the design's sample (3.5: "steps": 6) and the detector read it
                    long steps = lastSteps < 0 ? 0 : Math.max(0, r.steps() - lastSteps);
                    lastSteps = r.steps();
                    var fix = new Frames.Fix(seq, r.at(), r.accuracyM(), r.speedKmh(), steps, r.mockFlag(), Instant.now());
                    if (replays) {
                        recent.addLast(fix);
                        Instant oldest = fix.deviceTs().minus(options.chaosReplay());
                        while (recent.peekFirst().deviceTs().isBefore(oldest)) recent.removeFirst();
                    }
                    PositionSink.Link before = link;
                    link = deliver(m, sink, link, fix, policy, end, replays ? recent : null);
                    if (link == null) return;
                    // after a reconnect with replays on, the position went out as the newest of the replay
                    if (link == before || !replays) stats.positionsSent.incrementAndGet();
                    stats.cells.add(h3.latLngToCellAddress(r.at().lat(), r.at().lon(), 9));
                    if (options.chaosDupPct() > 0 && random.nextInt(100) < options.chaosDupPct()) {
                        link = deliver(m, sink, link, fix, policy, end, null); // the same position again, same deviceSeq
                        if (link == null) return;
                        stats.duplicatesSent.incrementAndGet();
                    }
                    if (replays && !Instant.now().isBefore(nextReplay)) {
                        // a phone back online: on /play a new socket first, then the last seconds again, oldest first
                        if (options.sink() == SwarmOptions.Sink.WS) {
                            link.close();
                            link = connect(m.playerId(), m.team(), sink, policy, end);
                            if (link == null) return;
                            stats.reconnects.incrementAndGet();
                        }
                        link = replay(m, sink, link, recent, policy, end);
                        if (link == null) return;
                        nextReplay = nextReplay.plus(options.chaosReplayEvery());
                    }
                    Thread.sleep(intervalMs);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                if (link != null) link.close();
            }
        };
    }

    /** How long a bot keeps trying to join before it plays on without a player row (counted in joinFailures). */
    static final Duration JOIN_FOR = Duration.ofMinutes(5);

    /** Joins, trying again while the ledger is busy or away (its 503 bulkhead), for {@link #JOIN_FOR} at most. */
    private void join(String playerId, String team, Instant end, Random random) {
        Instant giveUp = Instant.now().plus(JOIN_FOR);
        if (end.isBefore(giveUp)) giveUp = end;
        switch (join.join(playerId, team, giveUp, random)) {
            case JOINED -> stats.joined.incrementAndGet();
            case ALREADY -> stats.alreadyJoined.incrementAndGet();
            case FAILED -> stats.joinFailures.incrementAndGet();
        }
    }

    /**
     * Opens a link, trying again with the {@link Reconnect} policy while it fails (the gateway's admission refuses
     * connections above 200 a second); null when the run ends first.
     */
    private PositionSink.Link connect(String playerId, String team, PositionSink sink, Reconnect policy, Instant end)
            throws InterruptedException {
        while (Instant.now().isBefore(end)) {
            try {
                PositionSink.Link link = sink.open(playerId, team);
                policy.connected();
                return link;
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                if (stats.connectFailures.incrementAndGet() <= 10) System.err.printf("%s: connect failed: %s%n", playerId, e);
                Duration wait = policy.next();
                Duration left = Duration.between(Instant.now(), end);
                Thread.sleep(wait.compareTo(left) < 0 ? wait : left.isNegative() ? Duration.ZERO : left);
            }
        }
        return null;
    }

    /**
     * Sends one position. If that fails (the gateway went away), connects again with the policy and, with replays on,
     * sends the last seconds again (the position among them), else the position. Returns the link it ends on; null
     * when the run ended before it could reconnect.
     */
    private PositionSink.Link deliver(Roster.Member m, PositionSink sink, PositionSink.Link link, Frames.Fix fix,
                                      Reconnect policy, Instant end, ArrayDeque<Frames.Fix> recent)
            throws InterruptedException {
        try {
            link.send(fix);
            return link;
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            if (stats.sendFailures.incrementAndGet() <= 10) System.err.printf("%s: send failed: %s%n", m.playerId(), e);
        }
        link.close();
        PositionSink.Link fresh = connect(m.playerId(), m.team(), sink, policy, end);
        if (fresh == null) return null;
        stats.reconnects.incrementAndGet();
        if (recent != null && !recent.isEmpty()) return replay(m, sink, fresh, recent, policy, end);
        return deliver(m, sink, fresh, fix, policy, end, null);
    }

    /** The last positions again, oldest first; the newest of them is the current one. */
    private PositionSink.Link replay(Roster.Member m, PositionSink sink, PositionSink.Link link, ArrayDeque<Frames.Fix> recent,
                                     Reconnect policy, Instant end) throws InterruptedException {
        for (Frames.Fix old : List.copyOf(recent)) {
            link = deliver(m, sink, link, old, policy, end, null);
            if (link == null) return null;
            stats.replayedSent.incrementAndGet();
        }
        return link;
    }

    /**
     * Chaos mode v2's poison messages (§3.15: "1 poison message/min"): {@code --chaos-poison-per-min} malformed
     * positions a minute from one extra player, {@code <prefix>_chaos}, in three kinds in turn. The gateway sends a
     * bad frame to presence.pings.dlt and keeps the socket (H14); the engine sends a bad record to
     * presence.pings.v1.cc-zone-engine.dlt and goes on.
     */
    private Runnable poison(PositionSink sink, Instant end) {
        String playerId = options.prefix() + "_chaos";
        String team = options.team(1);
        Duration every = Duration.ofMillis(60_000 / options.chaosPoisonPerMin());
        String[] kafka = {
                "{\"type\":\"PlayerPosition\",\"playerId\":\"" + playerId + "\",\"h3\":\"not-a-cell\",\"deviceSeq\":1}",
                "{\"type\":\"PlayerPosition\",\"playerId\":\"" + playerId + "\"",
                "[\"not\",\"an\",\"object\"]"};
        String[] ws = {
                "{\"type\":\"position\",\"deviceSeq\":\"one\",\"lat\":\"north\"}",
                "{\"type\":\"position\",\"deviceSeq\":",
                "[\"not\",\"an\",\"object\"]"};
        String[] kinds = options.sink() == SwarmOptions.Sink.KAFKA ? kafka : ws;
        return () -> {
            if (join != null) join(playerId, team, end, new Random(options.seed()));
            Reconnect policy = new Reconnect(new Random(options.seed()));
            PositionSink.Link link = null;
            try {
                link = connect(playerId, team, sink, policy, end);
                for (int i = 0; link != null && Instant.now().plus(every).isBefore(end); i++) {
                    Thread.sleep(every);
                    try {
                        link.sendRaw(kinds[i % kinds.length]);
                        stats.poisonSent.incrementAndGet();
                    } catch (InterruptedException e) {
                        throw e;
                    } catch (Exception e) {
                        link.close();
                        link = connect(playerId, team, sink, policy, end);
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                if (link != null) link.close();
            }
        };
    }

    public SwarmStats stats() {
        return stats;
    }
}
