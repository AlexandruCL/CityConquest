package cityconquest.bots;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Joins a bot to its team through the ledger, as the design's bot swarm does (§3.3: "join team, profile"):
 * {@code POST /v1/players} with the dev token {@code Bearer dev-<playerId>} (contracts/keycloak-roles.md). The ledger
 * then knows the player's team; once it emits PlayerJoined, the engine takes the team from there.
 */
public final class LedgerJoin {
    public enum Result { JOINED, ALREADY, FAILED }

    private final URI players;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public LedgerJoin(URI ledger) {
        this.players = ledger.resolve("/v1/players");
    }

    public Result join(String playerId, String team) {
        String body = "{\"handle\":\"" + playerId + "\",\"teamId\":\"" + team + "\"}";
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(players)
                    .timeout(Duration.ofSeconds(5))
                    .header("Authorization", "Bearer dev-" + playerId)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            return switch (r.statusCode()) {
                case 201 -> Result.JOINED;
                case 409 -> Result.ALREADY; // joined on an earlier run
                default -> Result.FAILED;
            };
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return Result.FAILED;
        }
    }
}
