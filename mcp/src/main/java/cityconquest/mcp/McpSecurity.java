package cityconquest.mcp;

import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class McpSecurity {
    @Bean SecurityFilterChain security(HttpSecurity http,
            @Value("${arena.auth}") String auth, @Value("${arena.issuer}") String issuer) throws Exception {
        http.csrf(config -> config.disable()).sessionManagement(config -> config.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(config -> config.requestMatchers("/actuator/health/**").permitAll()
                        .requestMatchers("/mcp").hasAnyAuthority("SCOPE_mcp:read", "SCOPE_mcp:propose")
                        .anyRequest().denyAll());
        if ("dev".equals(auth)) {
            http.exceptionHandling(config -> config.authenticationEntryPoint((request, response, error) ->
                    response.sendError(401)));
            http.addFilterBefore(new OncePerRequestFilter() {
                @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                        FilterChain chain) throws ServletException, IOException {
                    String token = request.getHeader(HttpHeaders.AUTHORIZATION);
                    if ("Bearer dev-mcp".equals(token) || "Bearer dev-mcp-proposer".equals(token)) {
                        var scopes = "Bearer dev-mcp".equals(token) ? List.of("mcp:read") : List.of("mcp:read", "mcp:propose");
                        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                                token.substring(7), null, scopes.stream().map(scope -> new SimpleGrantedAuthority("SCOPE_" + scope)).toList()));
                    }
                    chain.doFilter(request, response);
                }
            }, AnonymousAuthenticationFilter.class);
        } else {
            if (!"oidc".equals(auth) || issuer.isBlank()) throw new IllegalArgumentException("Set AUTH=dev or configure OIDC_ISSUER");
            http.oauth2ResourceServer(config -> config.jwt(jwt -> jwt.decoder(JwtDecoders.fromIssuerLocation(issuer))));
        }
        return http.build();
    }
}
