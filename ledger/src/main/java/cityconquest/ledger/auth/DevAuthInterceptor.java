package cityconquest.ledger.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** AUTH=dev: "Authorization: Bearer dev-<playerId>" makes the caller <playerId>. Only /v1/** is checked. */
@Configuration
public class DevAuthInterceptor implements HandlerInterceptor, WebMvcConfigurer {
    public static final String CALLER = "caller";
    private static final String BEARER = "Bearer dev-";

    DevAuthInterceptor(@Value("${ledger.auth.mode}") String mode) {
        if (!"dev".equals(mode)) {
            throw new IllegalStateException("Only AUTH=dev is supported until Keycloak lands in Week 2");
        }
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/v1/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith(BEARER) || header.substring(BEARER.length()).isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "expected Authorization: Bearer dev-<playerId>");
        }
        request.setAttribute(CALLER, header.substring(BEARER.length()));
        return true;
    }
}
