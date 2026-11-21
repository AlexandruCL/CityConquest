package cityconquest.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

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
    void aBotThatCannotConnectIsCountedAndTheRunStillEnds() throws Exception {
        SwarmOptions options = SwarmOptions.parse(new String[] {"--bots", "2", "--duration-s", "1",
                "--join", "false", "--ws-url", "ws://127.0.0.1:1/play"}, Map.of());
        SwarmStats stats = new BotSwarm(options).run();
        assertThat(stats.connected.get()).isZero();
        assertThat(stats.connectFailures.get()).isEqualTo(2);
    }
}
