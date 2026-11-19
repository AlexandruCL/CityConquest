package cityconquest.query;

import java.util.Arrays;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoders;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.authentication.AuthenticationWebFilter;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.oauth2.server.resource.web.server.authentication.ServerBearerTokenAuthenticationConverter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Configuration
@EnableWebFluxSecurity
class QuerySecurity {
    @Bean SecurityWebFilterChain queryFilterChain(ServerHttpSecurity http,
            @Value("${arena.auth}") String auth, @Value("${arena.issuer}") String issuer,
            @Value("${arena.origins}") String origins) {
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(Arrays.stream(origins.split(",")).map(String::trim).toList());
        cors.setAllowedMethods(List.of("GET", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Authorization", "Accept"));
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/v1/**", cors);

        http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .cors(config -> config.configurationSource(source))
                .authorizeExchange(config -> config.pathMatchers("/actuator/health/**", "/openapi.yaml").permitAll()
                        .pathMatchers("/v1/hexes", "/v1/hexes/*/history", "/v1/leaderboards/**").permitAll()
                        .pathMatchers("/v1/dlq", "/v1/stream/console", "/v1/detector/quality").hasAnyRole("MODERATOR", "ADMIN")
                        .pathMatchers("/v1/**").hasAnyAuthority("ROLE_MODERATOR", "ROLE_ADMIN", "SCOPE_mcp:read", "SCOPE_mcp:propose")
                        .anyExchange().denyAll());

        if ("dev".equals(auth)) {
            ReactiveAuthenticationManager manager = request -> {
                String token = request.getCredentials().toString();
                String authority = switch (token) {
                    case "dev-moderator" -> "ROLE_MODERATOR";
                    case "dev-admin" -> "ROLE_ADMIN";
                    case "dev-mcp", "dev-mcp-proposer" -> "SCOPE_mcp:read";
                    default -> token.matches("dev-[A-Za-z0-9._:-]{1,180}") ? "ROLE_PLAYER" : null;
                };
                if (authority == null) return Mono.error(new org.springframework.security.authentication.BadCredentialsException("Unknown dev token"));
                return Mono.just(new UsernamePasswordAuthenticationToken(token, null, List.of(new SimpleGrantedAuthority(authority))));
            };
            var dev = new AuthenticationWebFilter(manager);
            dev.setServerAuthenticationConverter(new ServerBearerTokenAuthenticationConverter());
            dev.setAuthenticationFailureHandler((exchange, error) -> {
                exchange.getExchange().getResponse().setStatusCode(org.springframework.http.HttpStatus.UNAUTHORIZED);
                return exchange.getExchange().getResponse().setComplete();
            });
            http.addFilterAt(dev, SecurityWebFiltersOrder.AUTHENTICATION);
            http.exceptionHandling(spec -> spec.authenticationEntryPoint((exchange, error) -> {
                exchange.getResponse().setStatusCode(org.springframework.http.HttpStatus.UNAUTHORIZED);
                return exchange.getResponse().setComplete();
            }));
        } else {
            if (!"oidc".equals(auth) || issuer.isBlank()) throw new IllegalArgumentException("Set AUTH=dev or configure OIDC_ISSUER");
            var scopes = new JwtGrantedAuthoritiesConverter();
            var converter = new ReactiveJwtAuthenticationConverter();
            converter.setJwtGrantedAuthoritiesConverter(jwt -> {
                var access = jwt.getClaimAsMap("realm_access");
                Object roles = access == null ? null : access.get("roles");
                var realm = roles instanceof List<?> list
                        ? Flux.fromIterable(list).map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                        : Flux.<SimpleGrantedAuthority>empty();
                return Flux.concat(Flux.fromIterable(scopes.convert(jwt)), realm);
            });
            http.oauth2ResourceServer(spec -> spec.jwt(jwt -> jwt.jwtDecoder(ReactiveJwtDecoders.fromIssuerLocation(issuer))
                    .jwtAuthenticationConverter(converter)));
        }
        return http.build();
    }
}
