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
        assertThat(stats.connectFailures.get()).isEqualTo(2);
    }
}
