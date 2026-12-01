package com.tre.gateway;

import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.server.ResponseStatusException;

/** Service down or unreachable: 503 Problem Details with {@code GW-503-UPSTREAM} (architecture 02 section 1). */
@RestControllerAdvice
class UpstreamErrorAdvice {

    private static final Logger log = LoggerFactory.getLogger(UpstreamErrorAdvice.class);

    @ExceptionHandler({ResourceAccessException.class, ConnectException.class, HttpTimeoutException.class})
    ResponseEntity<ProblemDetail> unreachable(Exception ex) {
        log.warn("event.action=upstream.unreachable error={}", ex.getMessage());
        return problem();
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ProblemDetail> status(ResponseStatusException ex) {
        if (ex.getStatusCode().value() == 503) {
            log.warn("event.action=upstream.unavailable reason={}", ex.getReason());
            return problem();
        }
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(ex.getStatusCode(), ex.getReason());
        pd.setProperty("code", "GW-" + ex.getStatusCode().value());
        pd.setProperty("correlationId", MDC.get("correlationId"));
        return ResponseEntity.status(ex.getStatusCode()).body(pd);
    }

    private static ResponseEntity<ProblemDetail> problem() {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "The service is not available right now. Please try again in a moment.");
        pd.setType(URI.create("https://errors.tre.local/GW-503-UPSTREAM"));
        pd.setTitle("Service Unavailable");
        pd.setProperty("code", "GW-503-UPSTREAM");
        pd.setProperty("correlationId", MDC.get("correlationId"));
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(pd);
    }
}
