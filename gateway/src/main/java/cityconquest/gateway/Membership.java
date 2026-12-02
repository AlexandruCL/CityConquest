package cityconquest.gateway;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A player's team and sanction version, written into PlayerPosition as {@code team} and {@code sanctionVersion}. From
 * PlayerJoined and PlayerSanctioned on game.events.v1 once the gateway has seen them, else from the ledger lookup at
 * hello.
 */
public record Membership(String team, long sanctionVersion) {

    /**
     * Looks a player up with the bearer token the ledger accepts for them; completes with null when the player is
     * unknown or the lookup fails.
     */
    public interface Lookup {
        CompletableFuture<Membership> find(String playerId, String bearer);

        Lookup NONE = (playerId, bearer) -> CompletableFuture.completedFuture(null);
    }

    /**
     * {@code GET /v1/players/me} on the ledger (openapi/ledger.yaml) with the player's own token: {@code dev-<playerId>}
     * under {@code AUTH=dev}, the handshake's Keycloak token under {@code AUTH=oidc} (contracts/keycloak-roles.md).
     */
    public static Lookup ledger(URI ledger) {
        URI me = ledger.resolve("/v1/players/me");
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        JsonMapper json = JsonMapper.builder().build();
        return (playerId, bearer) -> http.sendAsync(HttpRequest.newBuilder(me).timeout(Duration.ofSeconds(2))
                        .header("Authorization", "Bearer " + bearer).GET().build(),
                        HttpResponse.BodyHandlers.ofString())
                .thenApply(r -> {
                    if (r.statusCode() != 200) return null;
                    JsonNode n = json.readTree(r.body());
                    String team = n.path("teamId").isString() ? n.get("teamId").stringValue() : null;
                    return team == null ? null : new Membership(team, n.path("sanctionVersion").asLong(0));
                })
                .exceptionally(e -> null);
    }
}
