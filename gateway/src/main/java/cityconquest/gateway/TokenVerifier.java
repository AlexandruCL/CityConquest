package cityconquest.gateway;

import java.net.URI;
import java.net.URL;
import java.util.Set;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.DefaultJOSEObjectTypeVerifier;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;

/**
 * {@code AUTH=oidc} (contracts/keycloak-roles.md, design §3.14): the WebSocket handshake carries the Keycloak access
 * token, and the player is its {@code sub}. RS256, issuer = {@code OIDC_ISSUER}, keys from {@code OIDC_JWK_SET_URI}
 * (cached; inside compose a different host than the issuer), expiry checked, no audience check, as the ledger.
 * Blocking on the first key fetch: call it off the event loop.
 */
public interface TokenVerifier {
    /** The token's subject, or an exception saying why the token is refused. */
    String subject(String token) throws Exception;

    static TokenVerifier oidc(String issuer, String jwkSetUri) throws Exception {
        URL keys = URI.create(jwkSetUri).toURL();
        JWKSource<SecurityContext> source = JWKSourceBuilder.create(keys).retrying(true).build();
        return keys(issuer, source);
    }

    static TokenVerifier keys(String issuer, JWKSource<SecurityContext> source) {
        DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
        processor.setJWSTypeVerifier(new DefaultJOSEObjectTypeVerifier<>(JOSEObjectType.JWT, null));
        processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, source));
        processor.setJWTClaimsSetVerifier(new DefaultJWTClaimsVerifier<>(
                new JWTClaimsSet.Builder().issuer(issuer).build(), Set.of("sub", "exp")));
        return token -> processor.process(token, null).getSubject();
    }
}
