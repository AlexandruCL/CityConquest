package cityconquest.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** AUTH=oidc (design §3.14): the /play handshake carries the Keycloak token, and hello must name its subject. */
class AuthIT {
    static GatewayMain.Gateway gateway;
    static URI play;
    static final List<String> bearers = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void start() throws Exception {
        TokenVerifierTest.keys();
        int port = TestKafka.freePort();
        var settings = new GatewaySettings(port, TestKafka.bootstrap(), "", 1, 5, new Hysteresis.Settings(15, 2), false,
                1, 1, 32768, new GatewaySettings.Auth("oidc", TokenVerifierTest.ISSUER, "unused"), 200);
        gateway = GatewayMain.start(settings, (id, bearer) -> {
            bearers.add(bearer);
            return CompletableFuture.completedFuture(new Membership("RED", 0));
        }, TokenVerifier.keys(TokenVerifierTest.ISSUER, new ImmutableJWKSet<>(new JWKSet(TokenVerifierTest.key.toPublicJWK()))));
        play = URI.create("ws://127.0.0.1:" + port + "/play");
    }

    @AfterAll
    static void stop() {
        if (gateway != null) gateway.close();
    }

    static String hello(String id) {
        return "{\"type\":\"hello\",\"playerId\":\"" + id + "\",\"lastDeviceSeq\":0}";
    }

    @Test
    void aValidTokenInTheHeaderLetsItsPlayerIn() throws Exception {
        String token = TokenVerifierTest.valid("pl_auth1");
        try (var c = GatewayIT.Client.open(play, Map.of("Authorization", "Bearer " + token))) {
            Thread.sleep(300); // the token is checked off the event loop; frames before that are dropped
            c.send(hello("pl_auth1"));
            assertThat(c.next().get("type").stringValue()).isEqualTo("welcome");
            assertThat(bearers).contains(token); // the ledger is asked with the player's own token
        }
    }

    @Test
    void theTokenMayComeAsAQueryParameter() throws Exception {
        String token = TokenVerifierTest.valid("pl_auth2");
        try (var c = GatewayIT.Client.open(URI.create(play + "?access_token=" + token))) {
            Thread.sleep(300);
            c.send(hello("pl_auth2"));
            assertThat(c.next().get("type").stringValue()).isEqualTo("welcome");
        }
    }

    @Test
    void helloForAnotherPlayerClosesTheSocket() throws Exception {
        String token = TokenVerifierTest.valid("pl_auth3");
        try (var c = GatewayIT.Client.open(play, Map.of("Authorization", "Bearer " + token))) {
            Thread.sleep(300);
            c.send(hello("pl_someone_else"));
            assertThat(c.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
        }
    }

    @Test
    void noTokenOrABadTokenClosesTheSocket() throws Exception {
        try (var c = GatewayIT.Client.open(play)) {
            assertThat(c.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
        }
        try (var c = GatewayIT.Client.open(play, Map.of("Authorization", "Bearer dev-pl_auth4"))) {
            assertThat(c.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
        }
    }
}
