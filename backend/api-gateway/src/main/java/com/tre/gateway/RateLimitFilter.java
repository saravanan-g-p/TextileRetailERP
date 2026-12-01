package com.tre.gateway;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Fixed one-minute windows per key (architecture 08 section 4): API calls per user, login starts
 * per client IP. Counters are per gateway instance (with two instances the effective limit doubles,
 * which is acceptable for runaway-client protection). Over limit: 429 Problem Details + Retry-After.
 * Registered inside the security chain, after authentication, so the user is known.
 */
class RateLimitFilter extends OncePerRequestFilter {

    private final GatewayProperties properties;
    private final Cache<String, AtomicInteger> windows = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(1)).maximumSize(200_000).build();

    RateLimitFilter(GatewayProperties properties) {
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        String key = null;
        int limit = 0;
        if (path.startsWith("/oauth2/authorization/")) {
            key = "login:" + request.getRemoteAddr();
            limit = properties.loginStartsPerMinute();
        } else if (path.startsWith("/api/")) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            key = "api:" + (auth != null && auth.isAuthenticated() ? auth.getName() : request.getRemoteAddr());
            limit = properties.apiRequestsPerMinute();
        }
        if (key != null) {
            long minute = System.currentTimeMillis() / 60_000;
            int count = windows.get(key + ":" + minute, k -> new AtomicInteger()).incrementAndGet();
            if (count > limit) {
                response.setStatus(429);
                response.setHeader("Retry-After", String.valueOf(60 - (System.currentTimeMillis() / 1000) % 60));
                response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                response.getWriter().write("{\"type\":\"https://errors.tre.local/GW-429-RATE-LIMIT\",\"title\":\"Too Many Requests\","
                        + "\"status\":429,\"detail\":\"Too many requests. Please slow down.\",\"code\":\"GW-429-RATE-LIMIT\"}");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
