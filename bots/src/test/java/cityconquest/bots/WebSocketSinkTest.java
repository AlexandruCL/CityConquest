package cityconquest.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WebSocketSinkTest {

    @Test
    void eachBotSaysHelloThenSendsPositionsOverPlay() throws Exception {
        try (TinyPlayServer server = new TinyPlayServer()) {
            SwarmOptions options = SwarmOptions.parse(new String[] {"--bots", "5", "--interval-ms", "100", "--duration-s", "2",
                    "--join", "false", "--ws-url", "ws://127.0.0.1:" + server.port() + "/play"}, Map.of());
            SwarmStats stats = new BotSwarm(options).run();

            assertThat(stats.connected.get()).isEqualTo(5);
            assertThat(stats.connectFailures.get()).isZero();
            assertThat(stats.sendFailures.get()).isZero();
            assertThat(stats.positionsSent.get()).isGreaterThanOrEqualTo(5 * 10);
            assertThat(stats.cells).containsExactly("891e1928ecfffff");

            List<String> hellos = server.received.stream().filter(f -> "hello".equals(Frames.type(f))).toList();
            assertThat(hellos).hasSize(5).allSatisfy(h -> assertThat(h).contains("\"lastDeviceSeq\":0"));
            assertThat(hellos).anySatisfy(h -> assertThat(h).contains("\"playerId\":\"bot_0005\""));
            long positions = server.received.stream().filter(f -> "position".equals(Frames.type(f))).count();
            assertThat(positions).isEqualTo(stats.positionsSent.get());
            assertThat(stats.hexProgressReceived.get()).isPositive();
            assertThat(server.handshakes).as("each connection carries a trace").hasSize(5)
                    .allSatisfy(h -> assertThat(h).containsPattern("(?i)traceparent: 00-[0-9a-f]{32}-[0-9a-f]{16}-01"));
        }
    }

    @Test
    void stepsAreTheStepsSinceThePreviousPosition() throws Exception {
        try (TinyPlayServer server = new TinyPlayServer()) {
            SwarmOptions options = SwarmOptions.parse(new String[] {"--bots", "3", "--scenario", "walk", "--cheaters-pct", "0",
                    "--interval-ms", "1000", "--duration-s", "6", "--join", "false",
                    "--ws-url", "ws://127.0.0.1:" + server.port() + "/play"}, Map.of());
            new BotSwarm(options).run();
            List<Long> steps = server.received.stream().filter(f -> "position".equals(Frames.type(f)))
                    .map(f -> Long.parseLong(f.replaceAll(".*\"steps\":(\\d+).*", "$1"))).toList();
            // 1 s between positions at 1.1-1.7 m/s and 0.75 m a step: 1 to 3 steps each, the first 0
            assertThat(steps).hasSizeGreaterThanOrEqualTo(12).allSatisfy(n -> assertThat(n).isBetween(0L, 3L));
            assertThat(steps.stream().filter(n -> n > 0).count()).as("walkers step").isGreaterThan(steps.size() / 2);
        }
    }

    @Test
    void withARampTheBotsArriveSpreadOverIt() throws Exception {
        try (TinyPlayServer server = new TinyPlayServer()) {
            SwarmOptions options = SwarmOptions.parse(new String[] {"--bots", "4", "--interval-ms", "100", "--duration-s", "4",
                    "--ramp-s", "2", "--join", "false", "--ws-url", "ws://127.0.0.1:" + server.port() + "/play"}, Map.of());
            long start = System.nanoTime();
            List<Long> arrivals = new java.util.concurrent.CopyOnWriteArrayList<>();
            Thread watch = Thread.ofVirtual().start(() -> {
                int seen = 0;
                while (seen < 4 && System.nanoTime() - start < 4_000_000_000L) {
                    int now = server.handshakes.size();
                    for (; seen < now; seen++) arrivals.add((System.nanoTime() - start) / 1_000_000);
                    Thread.onSpinWait();
                }
            });
            SwarmStats stats = new BotSwarm(options).run();
            watch.join();
            assertThat(stats.connected.get()).isEqualTo(4);
            // bot i of 4 arrives at (i-1)/4 of 2 s: 0, 0.5, 1 and 1.5 s
            assertThat(arrivals).hasSize(4);
            assertThat(arrivals.getLast() - arrivals.getFirst()).isBetween(1300L, 2500L);
        }
    }

    @Test
    void refusedBotsComeBackWithTheReconnectPolicy() throws Exception {
        try (TinyPlayServer server = new TinyPlayServer()) {
            server.refuse.set(6); // the gateway's admission answers 503 to the first six handshakes
            SwarmOptions options = SwarmOptions.parse(new String[] {"--bots", "4", "--interval-ms", "200", "--duration-s", "8",
                    "--join", "false", "--ws-url", "ws://127.0.0.1:" + server.port() + "/play"}, Map.of());
            SwarmStats stats = new BotSwarm(options).run();
            assertThat(server.refused.get()).isEqualTo(6);
            assertThat(stats.connectFailures.get()).isEqualTo(6);
            assertThat(stats.connected.get()).as("every bot got in").isEqualTo(4);
        }
    }

    @Test
    void botsReconnectWhenTheGatewayGoesAwayAndReplayTheirLastSeconds() throws Exception {
        try (TinyPlayServer server = new TinyPlayServer()) {
            SwarmOptions options = SwarmOptions.parse(new String[] {"--bots", "3", "--interval-ms", "100", "--duration-s", "7",
                    "--join", "false", "--ws-url", "ws://127.0.0.1:" + server.port() + "/play",
                    "--chaos-replay-s", "1", "--chaos-replay-every-s", "60"}, Map.of());
            Thread killer = Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(2000);
                    server.dropAll();
                } catch (InterruptedException ignored) {
                    // test ends
                }
            });
            SwarmStats stats = new BotSwarm(options).run();
            killer.join();
            assertThat(stats.sendFailures.get()).as("the dropped sockets").isGreaterThanOrEqualTo(3);
            assertThat(stats.reconnects.get()).isGreaterThanOrEqualTo(3);
            assertThat(stats.replayedSent.get()).as("the last second again after the reconnect").isPositive();
            long hellos = server.received.stream().filter(f -> "hello".equals(Frames.type(f))).count();
            assertThat(hellos).isGreaterThanOrEqualTo(6);
            long positionsAfter = server.received.stream().filter(f -> "position".equals(Frames.type(f))).count();
            assertThat(positionsAfter).isGreaterThan(stats.positionsSent.get());
        }
    }

    @Test
    void chaosV2SendsDuplicatesReplaysAndPoisonFramesFromItsOwnPlayer() throws Exception {
        try (TinyPlayServer server = new TinyPlayServer()) {
            SwarmOptions options = SwarmOptions.parse(new String[] {"--bots", "5", "--interval-ms", "100", "--duration-s", "4",
                    "--join", "false", "--ws-url", "ws://127.0.0.1:" + server.port() + "/play",
                    "--chaos", "v2", "--chaos-replay-s", "1", "--chaos-replay-every-s", "2", "--chaos-poison-per-min", "60"},
                    Map.of());
            assertThat(options.chaosDupPct()).isEqualTo(10);
            assertThat(options.chaosPoisonPerMin()).isEqualTo(60);
            SwarmStats stats = new BotSwarm(options).run();
            assertThat(stats.duplicatesSent.get()).isPositive();
            assertThat(stats.replayedSent.get()).isPositive();
            assertThat(stats.poisonSent.get()).isBetween(2L, 4L);
            assertThat(server.received).anySatisfy(f -> assertThat(f).contains("\"playerId\":\"bot_chaos\""));
            assertThat(server.received.stream().filter(f -> Frames.type(f) == null || f.contains("\"lat\":\"north\"")).count())
                    .as("malformed frames").isEqualTo(stats.poisonSent.get());
        }
    }

    @Test
    void chaosModeSendsDuplicatesAndReplaysTheLastSecondsAfterAReconnect(@TempDir Path dir) throws Exception {
        try (TinyPlayServer server = new TinyPlayServer()) {
            Path labels = dir.resolve("labels.csv");
            SwarmOptions options = SwarmOptions.parse(new String[] {"--bots", "3", "--interval-ms", "100", "--duration-s", "3",
                    "--join", "false", "--ws-url", "ws://127.0.0.1:" + server.port() + "/play",
                    "--chaos-dup-pct", "50", "--chaos-replay-s", "1", "--chaos-replay-every-s", "1",
                    "--labels-file", labels.toString()}, Map.of());
            SwarmStats stats = new BotSwarm(options).run();

            assertThat(stats.sendFailures.get()).isZero();
            assertThat(stats.duplicatesSent.get()).isPositive();
            assertThat(stats.replayedSent.get()).isPositive();
            assertThat(stats.reconnects.get()).isGreaterThanOrEqualTo(3);
            long frames = stats.positionsSent.get() + stats.duplicatesSent.get() + stats.replayedSent.get();
            for (int i = 0; i < 40 && server.received.stream().filter(f -> "position".equals(Frames.type(f))).count() < frames; i++) {
                Thread.sleep(50); // the server reads each socket on its own thread
            }
            List<String> positions = server.received.stream().filter(f -> "position".equals(Frames.type(f))).toList();
            assertThat(positions).hasSize((int) (stats.positionsSent.get() + stats.duplicatesSent.get() + stats.replayedSent.get()));
            long hellos = server.received.stream().filter(f -> "hello".equals(Frames.type(f))).count();
            assertThat(hellos).as("one per connection").isEqualTo(stats.connected.get() + stats.reconnects.get());
            assertThat(positions.stream().distinct().count()).as("duplicates and replays are the same frames again")
                    .isEqualTo(stats.positionsSent.get());

            assertThat(Files.readAllLines(labels)).hasSize(4).first().isEqualTo("day,player_id,cheating,pattern");
        }
    }

    @Test
    void theSeededNightRunsEveryKindOfBot() throws Exception {
        try (TinyPlayServer server = new TinyPlayServer()) {
            SwarmOptions options = SwarmOptions.parse(new String[] {"--bots", "90", "--scenario", "night", "--team", "all",
                    "--interval-ms", "100", "--duration-s", "2", "--join", "false",
                    "--ws-url", "ws://127.0.0.1:" + server.port() + "/play"}, Map.of());
            SwarmStats stats = new BotSwarm(options).run();
            assertThat(stats.connected.get()).isEqualTo(90);
            assertThat(stats.connectFailures.get()).isZero();
            assertThat(stats.sendFailures.get()).isZero();
            assertThat(stats.cheaters.get()).isEqualTo(7);
            assertThat(stats.positionsSent.get()).isGreaterThanOrEqualTo(90 * 10);
            assertThat(stats.cells.size()).as("streets, tram lines and the 8 dorm hexes").isGreaterThan(30);
        }
    }

    @Test
    void aBotThatCannotConnectIsCountedAndTheRunStillEnds() throws Exception {
        SwarmOptions options = SwarmOptions.parse(new String[] {"--bots", "2", "--duration-s", "1",
                "--join", "false", "--ws-url", "ws://127.0.0.1:1/play"}, Map.of());
        SwarmStats stats = new BotSwarm(options).run();
        assertThat(stats.connected.get()).isZero();
        assertThat(stats.connectFailures.get()).as("one try each: the next comes after the 1 s run").isEqualTo(2);
    }
}
