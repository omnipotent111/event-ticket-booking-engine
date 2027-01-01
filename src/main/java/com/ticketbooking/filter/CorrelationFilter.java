package com.ticketbooking.filter;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE + 10)
public class CorrelationFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(CorrelationFilter.class);

    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = request.getHeader("X-Correlation-ID");
        if (id == null || !id.matches("[a-zA-Z0-9._-]{1,80}")) id = UUID.randomUUID().toString();
        response.setHeader("X-Correlation-ID", id);
        try (var ignored = MDC.putCloseable("correlationId", id)) {
            long start = System.nanoTime();
            chain.doFilter(request, response);
            log.atInfo().addKeyValue("method", request.getMethod()).addKeyValue("status", response.getStatus())
                .addKeyValue("elapsedMs", (System.nanoTime()-start)/1000000).log("HTTP request");
        }
    }
}
