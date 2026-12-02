package cityconquest.ledger.trace;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Runs before Spring Security's chain (order -100), so 401 and 403 lines carry the traceparent too. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class TraceparentFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Traceparent.set(request.getHeader(Traceparent.KEY));
        try {
            chain.doFilter(request, response);
        } finally {
            Traceparent.clear();
        }
    }
}
