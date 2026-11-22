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
 * A player's team and sanction version, the interim {@code team} and {@code sanctionVersion} of PlayerPosition that
 * zone-engine uses until the ledger emits PlayerJoined and PlayerSanctioned.
 */
public record Membership(String team, long sanctionVersion) {

    /** Looks a player up; completes with null when the player is unknown or the lookup fails. */
    public interface Lookup {
        CompletableFuture<Membership> find(String playerId);

        Lookup NONE = playerId -> CompletableFuture.completedFuture(null);
    }

    /**
     * {@code GET /v1/players/me} on the ledger with the dev token {@code Bearer dev-<playerId>}
     * (contracts/keycloak-roles.md, openapi/ledger.yaml). Keycloak replaces the token in Week 2.
     */
    public static Lookup ledger(URI ledger) {
        URI me = ledger.resolve("/v1/players/me");
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        JsonMapper json = JsonMapper.builder().build();
        return playerId -> http.sendAsync(HttpRequest.newBuilder(me).timeout(Duration.ofSeconds(2))
                        .header("Authorization", "Bearer dev-" + playerId).GET().build(),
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
