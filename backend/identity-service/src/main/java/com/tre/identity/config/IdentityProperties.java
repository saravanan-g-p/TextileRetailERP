package com.tre.identity.config;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * All identity settings. Secrets (client secret, keystore password, bootstrap password) come
 * only from external config or environment variables, never from this repository.
 */
@ConfigurationProperties("tre.identity")
public record IdentityProperties(
        String issuer,
        Signing signing,
        GatewayClient gatewayClient,
        @DefaultValue Tokens tokens,
        @DefaultValue Lockout lockout,
        @DefaultValue Password password,
        @DefaultValue BootstrapAdmin bootstrapAdmin,
        @DefaultValue Override override) {

    public record Signing(String keystorePath, String keystorePassword, @DefaultValue("tre-jwt") String keyAlias,
            @DefaultValue("false") boolean generateIfMissing) {
    }

    public record GatewayClient(@DefaultValue("tre-gateway") String clientId, String clientSecret,
            List<String> redirectUris, List<String> postLogoutRedirectUris) {
    }

    /** Access 10 min, refresh 8 h back office (architecture 05 section 3). */
    public record Tokens(@DefaultValue("PT10M") Duration accessTokenTtl, @DefaultValue("PT8H") Duration refreshTokenTtl) {
    }

    /** BR-SEC-01 defaults: 5 failures lock the account for 15 minutes. */
    public record Lockout(@DefaultValue("5") int maxFailures, @DefaultValue("PT15M") Duration lockDuration) {
    }

    /** Password policy: minimum length, letters and digits, not one of the last N. */
    public record Password(@DefaultValue("10") int minLength, @DefaultValue("5") int historyCount) {
    }

    /** First-start admin, created only when no user exists. Remove the password after first login. */
    public record BootstrapAdmin(@DefaultValue("admin") String username, String password) {
    }

    /** POS supervisor override token lifetime (architecture 05 section 5). */
    public record Override(@DefaultValue("PT2M") Duration ttl, @DefaultValue("5") int maxPerMinutePerRequester) {
    }
}
