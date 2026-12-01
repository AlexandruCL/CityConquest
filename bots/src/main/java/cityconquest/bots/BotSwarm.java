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
 * labels ({@link Labels}). Chaos mode v1 sends duplicate positions and replays recent ones. Prints one JSON line of
 * counters when it ends.
 */
public final class BotSwarm {
    private final SwarmOptions options;
    private final H3Core h3;
    private final SwarmStats stats = new SwarmStats();
    private final LedgerJoin join;

    public BotSwarm(SwarmOptions options) throws IOException {
        this.options = options;
        this.h3 = H3Core.newInstance();
        this.join = options.join() ? new LedgerJoin(options.ledgerUrl()) : null;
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
        return () -> {
            if (join != null) {
                switch (join.join(m.playerId(), m.team())) {
                    case JOINED -> stats.joined.incrementAndGet();
                    case ALREADY -> stats.alreadyJoined.incrementAndGet();
                    case FAILED -> stats.joinFailures.incrementAndGet();
                }
            }
            PositionSink.Link link = null;
            try {
                link = sink.open(m.playerId(), m.team());
                stats.connected.incrementAndGet();
                Thread.sleep(random.nextLong(intervalMs)); // spread the bots over one interval
                ArrayDeque<Frames.Fix> recent = new ArrayDeque<>();
                Instant nextReplay = Instant.now().plus(Duration.ofMillis(
                        random.nextLong(Math.max(1, options.chaosReplayEvery().toMillis())) + options.chaosReplay().toMillis()));
                for (long seq = firstSeq; Instant.now().isBefore(end); seq++) {
                    Behaviour.Report r = behaviour.next(intervalMs / 1000.0);
                    var fix = new Frames.Fix(seq, r.at(), r.accuracyM(), r.speedKmh(), r.steps(), r.mockFlag(), Instant.now());
                    if (!send(m, link, fix)) return;
                    stats.positionsSent.incrementAndGet();
                    stats.cells.add(h3.latLngToCellAddress(r.at().lat(), r.at().lon(), 9));
                    if (options.chaosDupPct() > 0 && random.nextInt(100) < options.chaosDupPct()) {
                        if (!send(m, link, fix)) return; // the same position again, same deviceSeq
                        stats.duplicatesSent.incrementAndGet();
                    }
                    if (replays) {
                        recent.addLast(fix);
                        Instant oldest = fix.deviceTs().minus(options.chaosReplay());
                        while (recent.peekFirst().deviceTs().isBefore(oldest)) recent.removeFirst();
                        if (!Instant.now().isBefore(nextReplay)) {
                            // a phone back online: on /play a new socket first, then the last seconds again, oldest first
                            if (options.sink() == SwarmOptions.Sink.WS) {
                                link.close();
                                link = sink.open(m.playerId(), m.team());
                                stats.reconnects.incrementAndGet();
                            }
                            for (Frames.Fix old : recent) {
                                if (!send(m, link, old)) return;
                                stats.replayedSent.incrementAndGet();
                            }
                            nextReplay = nextReplay.plus(options.chaosReplayEvery());
                        }
                    }
                    Thread.sleep(intervalMs);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                stats.connectFailures.incrementAndGet();
                System.err.printf("%s: connect failed: %s%n", m.playerId(), e);
            } finally {
                if (link != null) link.close();
            }
        };
    }

    /** Sends one position; false (and the bot stops) when that fails. */
    private boolean send(Roster.Member m, PositionSink.Link link, Frames.Fix fix) {
        try {
            link.send(fix);
            return true;
        } catch (Exception e) {
            stats.sendFailures.incrementAndGet();
            System.err.printf("%s: send failed, stopping: %s%n", m.playerId(), e);
            return false;
        }
    }

    public SwarmStats stats() {
        return stats;
    }
}
