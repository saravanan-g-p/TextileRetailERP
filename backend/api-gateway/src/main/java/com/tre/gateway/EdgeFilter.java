package com.tre.gateway;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * First filter at the edge (architecture 05 section 6, 08 section 1):
 * <ul>
 *   <li>drops browser-supplied {@code Authorization}, {@code X-User-*} and {@code X-Correlation-Id}
 *       headers; the gateway adds its own after this filter (token relay);</li>
 *   <li>creates a correlation id for every request and returns it to the browser.</li>
 * </ul>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class EdgeFilter extends OncePerRequestFilter {

    static final String CORRELATION = "X-Correlation-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = UUID.randomUUID().toString();
        MDC.put("correlationId", id);
        response.setHeader(CORRELATION, id);
        try {
            chain.doFilter(new SanitizedRequest(request, id), response);
        } finally {
            MDC.remove("correlationId");
        }
    }

    static final class SanitizedRequest extends HttpServletRequestWrapper {
        private final String correlationId;

        SanitizedRequest(HttpServletRequest request, String correlationId) {
            super(request);
            this.correlationId = correlationId;
        }

        private static boolean blocked(String name) {
            String n = name.toLowerCase(Locale.ROOT);
            return n.equals("authorization") || n.startsWith("x-user-") || n.equals("x-correlation-id");
        }

        @Override
        public String getHeader(String name) {
            if (CORRELATION.equalsIgnoreCase(name)) {
                return correlationId;
            }
            return blocked(name) ? null : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            if (CORRELATION.equalsIgnoreCase(name)) {
                return Collections.enumeration(Set.of(correlationId));
            }
            return blocked(name) ? Collections.emptyEnumeration() : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            Set<String> names = new LinkedHashSet<>();
            for (String n : Collections.list(super.getHeaderNames())) {
                if (!blocked(n)) {
                    names.add(n);
                }
            }
            names.add(CORRELATION);
            return Collections.enumeration(names);
        }
    }
}
