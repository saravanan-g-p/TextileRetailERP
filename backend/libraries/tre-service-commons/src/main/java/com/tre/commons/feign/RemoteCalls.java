package com.tre.commons.feign;

import com.tre.commons.error.BusinessException;
import com.tre.commons.error.DependencyUnavailableException;
import feign.FeignException;
import feign.RetryableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Synchronous calls to other services, run on the caller's thread so the user's token and correlation id travel
 * with them (a thread-pool time limiter would lose both). Feign connect/read timeouts bound the wait.
 *
 * <ul>
 *   <li>Circuit breaker per dependency: opens at 50 % failures over 20 calls, half-open after 15 s (architecture 03, Saga B).</li>
 *   <li>Only "unavailable" failures count (connection refused, timeout, 5xx). A 4xx is a business answer: it is passed
 *       through with the upstream code and message and never trips the breaker.</li>
 *   <li>Retries (200 ms, then 600 ms) only when the caller says the call is safe to repeat (a read, or a write with an
 *       idempotency key).</li>
 * </ul>
 */
public class RemoteCalls {

    private static final long[] BACKOFF_MS = {200, 600};

    private final CircuitBreakerRegistry registry;
    private final ObjectMapper mapper;

    public RemoteCalls(ObjectMapper mapper) {
        this.mapper = mapper;
        this.registry = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(20)
                .minimumNumberOfCalls(10)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(15))
                .permittedNumberOfCallsInHalfOpenState(3)
                .recordException(RemoteCalls::isUnavailable)
                .build());
    }

    public <T> T call(String dependency, boolean repeatable, Supplier<T> call) {
        CircuitBreaker breaker = registry.circuitBreaker(dependency);
        int attempts = repeatable ? BACKOFF_MS.length + 1 : 1;
        RuntimeException last = null;
        for (int attempt = 0; attempt < attempts; attempt++) {
            try {
                return breaker.executeSupplier(call);
            } catch (CallNotPermittedException e) {
                throw new DependencyUnavailableException(dependency, e);
            } catch (FeignException e) {
                if (!isUnavailable(e)) {
                    throw translate(dependency, e);
                }
                last = e;
            } catch (RuntimeException e) {
                if (!isUnavailable(e)) {
                    throw e;
                }
                last = e;
            }
            if (attempt < attempts - 1) {
                sleep(BACKOFF_MS[attempt]);
            }
        }
        throw new DependencyUnavailableException(dependency, last);
    }

    static boolean isUnavailable(Throwable t) {
        if (t instanceof RetryableException) {
            return true;
        }
        if (t instanceof FeignException fe) {
            return fe.status() < 0 || fe.status() >= 500 || fe.status() == 429;
        }
        return t instanceof java.io.IOException || t.getCause() instanceof java.io.IOException;
    }

    /** Pass the upstream business error through (same status, code and message) so the user sees the real reason. */
    BusinessException translate(String dependency, FeignException e) {
        HttpStatus status = HttpStatus.resolve(e.status());
        String code = null;
        String detail = null;
        try {
            if (e.responseBody().isPresent()) {
                JsonNode body = mapper.readTree(StandardCharsets.UTF_8.decode(e.responseBody().get()).toString());
                code = body.path("code").asString(null);
                detail = body.path("detail").asString(null);
            }
        } catch (RuntimeException ignored) {
            // not a problem document; fall back to a generic message
        }
        if (status == HttpStatus.UNAUTHORIZED || status == HttpStatus.FORBIDDEN) {
            return BusinessException.forbidden(code == null ? "DEP-403-" + dependency.toUpperCase(java.util.Locale.ROOT) : code,
                    detail == null ? "You do not have access to this " + dependency + " data." : detail);
        }
        return new BusinessException(status == null ? HttpStatus.BAD_GATEWAY : status,
                code == null ? "DEP-" + e.status() + "-" + dependency.toUpperCase(java.util.Locale.ROOT) : code,
                detail == null ? dependency + " refused the request." : detail);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}
