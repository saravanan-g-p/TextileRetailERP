package com.tre.sales.override;

import com.tre.commons.error.BusinessException;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

/**
 * Verifies supervisor override tokens issued by identity-service ({@code POST /v1/overrides}). They are signed with
 * the same keys as access tokens but carry audience {@code tre-override} and header type {@code override+jwt}, so an
 * access token can never pass as an override and an override can never call an API. Kept out of the bean context as a
 * private decoder on purpose: declaring a second JwtDecoder bean would replace the API token decoder.
 */
@Component
public class OverrideTokens {

    public static final String AUDIENCE = "tre-override";
    public static final String TYPE = "override+jwt";

    private final NimbusJwtDecoder decoder;

    OverrideTokens(@Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri}") String jwkSetUri,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer) {
        this.decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
                .validateType(false) // checked below: the type must be override+jwt, not the default JWT
                .build();
        OAuth2TokenValidator<Jwt> audience = jwt -> jwt.getAudience() != null && jwt.getAudience().contains(AUDIENCE)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Not an override token", null));
        OAuth2TokenValidator<Jwt> type = jwt -> TYPE.equals(jwt.getHeaders().get("typ"))
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Wrong token type", null));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(java.time.Duration.ZERO),
                new JwtIssuerValidator(issuer), audience, type));
    }

    /** Decodes and checks signature, expiry, issuer, audience and type. Business binding is checked by the caller. */
    public Grant decode(String token) {
        if (token == null || token.isBlank()) {
            throw BusinessException.forbidden("SAL-403-OVERRIDE-REQUIRED", "A supervisor override is required.");
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(token.strip());
        } catch (JwtException e) {
            throw BusinessException.forbidden("SAL-403-OVERRIDE-INVALID",
                    "The supervisor approval is not valid or has expired (2 minutes). Ask for it again.");
        }
        Object loc = jwt.getClaims().get("loc");
        Long locationId = loc instanceof Number n ? n.longValue() : loc == null ? null : Long.valueOf(loc.toString());
        String val = jwt.getClaimAsString("val");
        List<String> roles = jwt.getClaimAsStringList("roles");
        return new Grant(jwt.getId(), jwt.getSubject(), jwt.getClaimAsString("name"), jwt.getClaimAsString("act"),
                jwt.getClaimAsString("ref_type"), jwt.getClaimAsString("ref_id"), locationId, jwt.getClaimAsString("req"),
                jwt.getClaimAsString("reason"), roles == null ? List.of() : roles, val == null ? null : new BigDecimal(val));
    }

    public record Grant(String grantId, String approvedBy, String approvedByName, String action, String referenceType,
            String referenceId, Long locationId, String requestedBy, String reasonCode, List<String> roles,
            BigDecimal approvedValue) {
    }
}
