package com.tre.gateway;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param contentSecurityPolicy CSP header for the frontends served through the gateway. {@code blob:} in script-src is
 *                              required by es-module-shims in shim mode (Native Federation's import maps): it loads
 *                              each rewritten module from a blob URL that the page's own script created. No
 *                              {@code unsafe-eval} and no third-party origins are allowed.
 * @param apiRequestsPerMinute  per-user API limit (architecture 08 section 4)
 * @param loginStartsPerMinute  per-IP limit on starting a login
 */
@ConfigurationProperties("tre.gateway")
public record GatewayProperties(
        @DefaultValue("default-src 'self'; script-src 'self' 'unsafe-inline' blob:; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'")
        String contentSecurityPolicy,
        @DefaultValue("600") int apiRequestsPerMinute,
        @DefaultValue("20") int loginStartsPerMinute,
        @DefaultValue("/") String postLogoutPath) {
}
