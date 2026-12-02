package cityconquest.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Date;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** AUTH=oidc with an in-test RSA key, as the ledger's tests do (no Keycloak container). */
class TokenVerifierTest {
    static final String ISSUER = "http://localhost:8180/realms/cityconquest";

    static RSAKey key, other;
    static TokenVerifier verifier;

    @BeforeAll
    static void keys() throws Exception {
        key = new RSAKeyGenerator(2048).keyID("k1").generate();
        other = new RSAKeyGenerator(2048).keyID("k1").generate();
        verifier = TokenVerifier.keys(ISSUER, new ImmutableJWKSet<>(new JWKSet(key.toPublicJWK())));
    }

    static String token(RSAKey signer, String issuer, String sub, Instant exp) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("k1").type(JOSEObjectType.JWT).build(),
                new JWTClaimsSet.Builder().issuer(issuer).subject(sub).expirationTime(Date.from(exp)).build());
        jwt.sign(new RSASSASigner(signer));
        return jwt.serialize();
    }

    /** A token for {@code sub} signed with the realm's key, valid for 5 minutes. */
    static String valid(String sub) throws Exception {
        return token(key, ISSUER, sub, Instant.now().plusSeconds(300));
    }

    @Test
    void theSubjectOfAValidTokenIsThePlayer() throws Exception {
        assertThat(verifier.subject(valid("pl_0417"))).isEqualTo("pl_0417");
    }

    @Test
    void refusesAWrongIssuerAnExpiredTokenAndAnotherKey() {
        assertThatThrownBy(() -> verifier.subject(token(key, "http://evil/realms/x", "pl_0417", Instant.now().plusSeconds(300))));
        assertThatThrownBy(() -> verifier.subject(token(key, ISSUER, "pl_0417", Instant.now().minusSeconds(300))));
        assertThatThrownBy(() -> verifier.subject(token(other, ISSUER, "pl_0417", Instant.now().plusSeconds(300))));
        assertThatThrownBy(() -> verifier.subject("dev-pl_0417"));
    }
}
