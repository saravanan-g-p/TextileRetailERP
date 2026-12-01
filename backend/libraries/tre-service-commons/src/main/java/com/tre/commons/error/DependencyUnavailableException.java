package com.tre.commons.error;

import org.springframework.http.HttpStatus;

/** A synchronous dependency (another service) is down or timed out. Never hides a failed write behind defaults. */
public class DependencyUnavailableException extends BusinessException {
    public DependencyUnavailableException(String dependency, Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "DEP-503-" + dependency.toUpperCase(java.util.Locale.ROOT),
                dependency + " is not reachable right now. Please try again in a moment.");
        if (cause != null) {
            initCause(cause);
        }
    }
}
