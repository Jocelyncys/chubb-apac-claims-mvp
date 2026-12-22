package demo.chubb.claims.claims;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

@Component
class CorrelationFilter extends OncePerRequestFilter {
    static final String HEADER = "X-Correlation-Id";
    static final String ATTRIBUTE = "claimCorrelationId";
    private static final Logger log = LoggerFactory.getLogger(CorrelationFilter.class);

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.equals("/api") && !path.startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String supplied = request.getHeader(HEADER);
        UUID correlation;
        try {
            correlation = supplied == null ? UUID.randomUUID() : UUID.fromString(supplied);
            if (supplied != null && !correlation.toString().equalsIgnoreCase(supplied)) {
                throw new IllegalArgumentException("Noncanonical UUID");
            }
        } catch (IllegalArgumentException invalid) {
            UUID generated = UUID.randomUUID();
            response.setHeader(HEADER, generated.toString());
            log.info("Rejected {} API request with invalid correlation header correlationId={}",
                    request.getMethod(), generated);
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, HEADER + " must be a UUID");
            return;
        }

        String echoed = supplied == null ? correlation.toString() : supplied;
        request.setAttribute(ATTRIBUTE, correlation);
        response.setHeader(HEADER, echoed);
        log.info("Received {} API request correlationId={}", request.getMethod(), echoed);
        chain.doFilter(request, response);
    }
}
