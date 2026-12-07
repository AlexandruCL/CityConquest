package cityconquest.ledger.http;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Bulkhead for virtual threads (design 1.3): at most ledger.http.max-concurrent requests run on /v1 and /internal,
 * the rest wait up to ledger.http.max-wait-ms and then get 503 with Retry-After. Runs right after TraceparentFilter
 * and before Spring Security; health checks never wait.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
class RequestLimitFilter extends OncePerRequestFilter {
    private final Semaphore permits;
    private final long waitMs;
    private final JsonMapper json;

    RequestLimitFilter(JsonMapper json, @Value("${ledger.http.max-concurrent}") int maxConcurrent,
                       @Value("${ledger.http.max-wait-ms}") long waitMs) {
        this.json = json;
        this.permits = new Semaphore(maxConcurrent, true);
        this.waitMs = waitMs;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !(path.startsWith("/v1/") || path.startsWith("/internal/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean taken;
        try {
            taken = permits.tryAcquire(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            taken = false;
        }
        if (!taken) { // nothing was acquired, so nothing is released
            refuse(request, response);
            return;
        }
        try {
            chain.doFilter(request, response);
        } finally {
            permits.release();
        }
    }

    private void refuse(HttpServletRequest request, HttpServletResponse response) throws IOException {
        var body = new LinkedHashMap<String, Object>();
        body.put("title", HttpStatus.SERVICE_UNAVAILABLE.getReasonPhrase());
        body.put("status", HttpStatus.SERVICE_UNAVAILABLE.value());
        body.put("detail", "the ledger is busy, try again");
        body.put("instance", request.getRequestURI());
        response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
        response.setHeader("Retry-After", "1");
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE); // no charset suffix, like the 401 and 403
        response.getOutputStream().write(json.writeValueAsBytes(body));
    }
}
