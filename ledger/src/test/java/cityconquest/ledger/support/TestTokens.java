package cityconquest.ledger.support;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;

/**
 * An RSA key, its JWKS served by a JDK HttpServer on a random loopback port, and a signer for JWTs shaped like Keycloak's.
 * Never stopped by hand: the JVM exit ends it, like the containers.
 */
public final class TestTokens {
    private static final String KID = "test-key";

    private final RSAKey key = generate();
    /** Same kid, other key material: a token signed with it names a published key but fails the signature check. */
    private final RSAKey otherKey = generate();
    private final String jwksUrl;

    public TestTokens() {
        try {
            byte[] jwks = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
            server.createContext("/jwks", exchange -> {
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, jwks.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(jwks);
                }
            });
            server.start();
            jwksUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/jwks";
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public String jwksUrl() {
        return jwksUrl;
    }

    /** Signed with the published key. {@code scope} is the space-separated claim; null leaves it out. */
    public String sign(String iss, String sub, Instant exp, List<String> roles, String scope) {
        return sign(key, iss, sub, exp, roles, scope);
    }

    /** Same claims, signed with a key the JWKS does not publish. */
    public String signWithOtherKey(String iss, String sub, Instant exp, List<String> roles, String scope) {
        return sign(otherKey, iss, sub, exp, roles, scope);
    }

    private static String sign(RSAKey signer, String iss, String sub, Instant exp, List<String> roles, String scope) {
        var claims = new JWTClaimsSet.Builder().issuer(iss).subject(sub).issueTime(new Date())
                .expirationTime(Date.from(exp)).claim("realm_access", Map.of("roles", roles));
        if (scope != null) {
            claims.claim("scope", scope);
        }
        try {
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KID).build(), claims.build());
            jwt.sign(new RSASSASigner(signer));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static RSAKey generate() {
        try {
            return new RSAKeyGenerator(2048).keyID(KID).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
