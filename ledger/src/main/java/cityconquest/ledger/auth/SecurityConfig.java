package cityconquest.ledger.auth;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.regex.Pattern;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import tools.jackson.databind.json.JsonMapper;

/**
 * One filter chain for both modes. AUTH=dev: "Bearer dev-id" tokens, no JWT decoding. AUTH=oidc: JWT resource server.
 * Identity and access rules: week_2_prompt.md section 1.
 */
@Configuration
class SecurityConfig {
    private static final Pattern DEV_ID = Pattern.compile("[A-Za-z0-9._:-]{1,180}");

    @Bean
    SecurityFilterChain ledgerFilterChain(HttpSecurity http, JsonMapper json,
            @Value("${ledger.auth.mode}") String mode,
            @Value("${ledger.auth.issuer}") String issuer,
            @Value("${ledger.auth.jwk-set-uri}") String jwkSetUri) throws Exception {
        if (!mode.equals("dev") && !mode.equals("oidc")) {
            throw new IllegalStateException("AUTH must be dev or oidc");
        }
        boolean dev = mode.equals("dev");
        if (!dev && issuer.isBlank()) {
            throw new IllegalStateException("AUTH=oidc needs ledger.auth.issuer (OIDC_ISSUER)");
        }
        if (!dev && jwkSetUri.isBlank()) {
            throw new IllegalStateException("AUTH=oidc needs ledger.auth.jwk-set-uri (OIDC_JWK_SET_URI)");
        }

        var problems = new ProblemJson(json, dev
                ? "expected Authorization: Bearer dev-<id>"
                : "a valid bearer token is required");

        http.csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(e -> e.authenticationEntryPoint(problems).accessDeniedHandler(problems))
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/actuator/health/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/v1/players").hasRole("PLAYER")
                        .requestMatchers(HttpMethod.GET, "/v1/players/me").hasRole("PLAYER")
                        .requestMatchers(HttpMethod.DELETE, "/v1/players/me").hasRole("PLAYER")
                        .requestMatchers(HttpMethod.POST, "/v1/proposals").hasAuthority("SCOPE_mcp:propose")
                        .requestMatchers(HttpMethod.POST, "/v1/proposals/*/approve", "/v1/proposals/*/reject",
                                "/v1/proposals/*/release")
                        .hasAnyRole("MODERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/v1/matches/*/start", "/v1/matches/*/stop").hasRole("ADMIN")
                        .anyRequest().authenticated());

        if (dev) {
            var provider = new DevAuthenticationProvider();
            http.oauth2ResourceServer(o -> o
                    .bearerTokenResolver(SecurityConfig::devBearerToken)
                    .authenticationManagerResolver(r -> new ProviderManager(provider))
                    .authenticationEntryPoint(problems)
                    .accessDeniedHandler(problems));
        } else {
            var decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
            // issuer plus the default timestamp checks
            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer)));
            var scopes = new JwtGrantedAuthoritiesConverter();
            scopes.setAuthoritiesClaimName("scope");
            var converter = new JwtAuthenticationConverter();
            converter.setJwtGrantedAuthoritiesConverter(jwt -> {
                List<GrantedAuthority> authorities = new ArrayList<>(scopes.convert(jwt));
                var realm = jwt.getClaimAsMap("realm_access");
                if (realm != null && realm.get("roles") instanceof List<?> roles) {
                    roles.forEach(r -> authorities.add(new SimpleGrantedAuthority("ROLE_" + r)));
                }
                return authorities;
            });
            http.oauth2ResourceServer(o -> o
                    .jwt(j -> j.decoder(decoder).jwtAuthenticationConverter(converter))
                    .authenticationEntryPoint(problems)
                    .accessDeniedHandler(problems));
        }
        return http.build();
    }

    /** Not Spring's default resolver: its token pattern has no ':' and dev ids may contain one. */
    private static String devBearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ") || header.substring(7).isBlank()) {
            return null;
        }
        return header.substring(7);
    }

    /** "dev-id" becomes caller id with the authorities of the dev-mode identity table. */
    static class DevAuthenticationProvider implements AuthenticationProvider {
        @Override
        public Authentication authenticate(Authentication authentication) {
            String token = ((BearerTokenAuthenticationToken) authentication).getToken();
            if (!token.startsWith("dev-") || !DEV_ID.matcher(token.substring(4)).matches()) {
                throw new BadCredentialsException("not a dev token");
            }
            String id = token.substring(4);
            List<String> authorities = switch (id) {
                case "moderator" -> List.of("ROLE_MODERATOR");
                case "admin" -> List.of("ROLE_ADMIN");
                case "mcp" -> List.of("SCOPE_mcp:read");
                case "mcp-proposer" -> List.of("SCOPE_mcp:read", "SCOPE_mcp:propose");
                default -> List.of("ROLE_PLAYER");
            };
            return UsernamePasswordAuthenticationToken.authenticated(id, null,
                    authorities.stream().map(SimpleGrantedAuthority::new).toList());
        }

        @Override
        public boolean supports(Class<?> authentication) {
            return BearerTokenAuthenticationToken.class.isAssignableFrom(authentication);
        }
    }

    /** 401 and 403 as application/problem+json, shaped like the Week 1 errors (title, status, detail, instance). */
    static class ProblemJson implements AuthenticationEntryPoint, AccessDeniedHandler {
        private final JsonMapper json;
        private final String unauthorizedDetail;

        ProblemJson(JsonMapper json, String unauthorizedDetail) {
            this.json = json;
            this.unauthorizedDetail = unauthorizedDetail;
        }

        @Override
        public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException e) {
            response.setHeader("WWW-Authenticate", "Bearer");
            write(request, response, HttpStatus.UNAUTHORIZED, unauthorizedDetail);
        }

        @Override
        public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException e) {
            write(request, response, HttpStatus.FORBIDDEN, "the caller lacks the role or scope this endpoint needs");
        }

        private void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status, String detail) {
            var body = new LinkedHashMap<String, Object>();
            body.put("title", status.getReasonPhrase());
            body.put("status", status.value());
            body.put("detail", detail);
            body.put("instance", request.getRequestURI());
            response.setStatus(status.value());
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE); // no charset suffix, like the Week 1 errors
            try {
                response.getOutputStream().write(json.writeValueAsBytes(body));
            } catch (IOException io) {
                throw new UncheckedIOException(io);
            }
        }
    }
}
