package cityconquest.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

class LedgerJoinTest {

    /** A stand-in for game-ledger's POST /v1/players: 201 the first time, 409 after. */
    static HttpServer ledger(List<String> requests) throws Exception {
        Set<String> joined = ConcurrentHashMap.newKeySet();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/players", ex -> {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(ex.getRequestMethod() + " " + auth + " " + ex.getRequestHeaders().getFirst("Content-Type") + " " + body);
            int status = joined.add(auth) ? 201 : 409;
            ex.sendResponseHeaders(status, -1);
            ex.close();
        });
        server.start();
        return server;
    }

    @Test
    void joinsWithTheDevTokenAndTreatsAConflictAsAlreadyJoined() throws Exception {
        List<String> requests = new CopyOnWriteArrayList<>();
        HttpServer server = ledger(requests);
        try {
            LedgerJoin join = new LedgerJoin(URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
            assertThat(join.join("bot_0001", "RED")).isEqualTo(LedgerJoin.Result.JOINED);
            assertThat(join.join("bot_0001", "RED")).isEqualTo(LedgerJoin.Result.ALREADY);
            assertThat(requests.getFirst())
                    .isEqualTo("POST Bearer dev-bot_0001 application/json {\"handle\":\"bot_0001\",\"teamId\":\"RED\"}");
        } finally {
            server.stop(0);
        }
        assertThat(new LedgerJoin(URI.create("http://127.0.0.1:1")).join("bot_0001", "RED"))
                .isEqualTo(LedgerJoin.Result.FAILED);
    }

    @Test
    void theSwarmJoinsEveryBotBeforeItMoves() throws Exception {
        List<String> requests = new CopyOnWriteArrayList<>();
        HttpServer ledger = ledger(requests);
        try (TinyPlayServer play = new TinyPlayServer()) {
            SwarmOptions options = SwarmOptions.parse(new String[] {"--bots", "3", "--team", "all", "--duration-s", "1",
                    "--interval-ms", "200", "--ws-url", "ws://127.0.0.1:" + play.port() + "/play",
                    "--ledger-url", "http://127.0.0.1:" + ledger.getAddress().getPort()}, Map.of());
            SwarmStats stats = new BotSwarm(options).run();
            assertThat(stats.joined.get()).isEqualTo(3);
            assertThat(stats.joinFailures.get()).isZero();
            assertThat(requests).anySatisfy(r -> assertThat(r).contains("dev-bot_0002").contains("\"teamId\":\"BLUE\""));
        } finally {
            ledger.stop(0);
        }
    }
}
