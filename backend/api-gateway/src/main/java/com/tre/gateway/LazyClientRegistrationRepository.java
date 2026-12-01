package com.tre.gateway;

import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;

/**
 * Resolves the identity-service OIDC metadata on first use instead of at startup, so the gateway
 * starts (and serves health and static files) even while identity-service is still starting or
 * down. Resolution is retried on every login attempt until it succeeds, then cached.
 */
class LazyClientRegistrationRepository implements ClientRegistrationRepository {

    static final String REGISTRATION_ID = "tre";
    private static final Logger log = LoggerFactory.getLogger(LazyClientRegistrationRepository.class);

    @ConfigurationProperties("tre.gateway.oidc")
    record OidcClientProperties(String issuerUri, String clientId, String clientSecret) {
    }

    private final OidcClientProperties properties;
    private final AtomicReference<ClientRegistration> resolved = new AtomicReference<>();

    LazyClientRegistrationRepository(OidcClientProperties properties) {
        if (properties.clientSecret() == null || properties.clientSecret().isBlank()) {
            throw new IllegalStateException("tre.gateway.oidc.client-secret must be configured (external config)");
        }
        this.properties = properties;
    }

    @Override
    public ClientRegistration findByRegistrationId(String registrationId) {
        if (!REGISTRATION_ID.equals(registrationId)) {
            return null;
        }
        ClientRegistration current = resolved.get();
        if (current != null) {
            return current;
        }
        try {
            ClientRegistration registration = ClientRegistrations.fromIssuerLocation(properties.issuerUri())
                    .registrationId(REGISTRATION_ID)
                    .clientId(properties.clientId())
                    .clientSecret(properties.clientSecret())
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                    .scope("openid", "profile")
                    .userNameAttributeName("sub")
                    .build();
            resolved.compareAndSet(null, registration);
            log.info("event.action=oidc.provider-resolved issuer={}", properties.issuerUri());
            return resolved.get();
        } catch (RuntimeException e) {
            log.warn("event.action=oidc.provider-unavailable issuer={} error={}", properties.issuerUri(), e.getMessage());
            throw new IllegalStateException("Sign-in service is not reachable. Try again in a moment.", e);
        }
    }
}
