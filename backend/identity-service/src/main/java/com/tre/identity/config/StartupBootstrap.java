package com.tre.identity.config;

import com.tre.identity.entity.AppUser;
import com.tre.identity.entity.UserRoleScope;
import com.tre.identity.repository.AppUserRepository;
import com.tre.identity.repository.RoleRepository;
import com.tre.identity.repository.UserRoleScopeRepository;
import com.tre.commons.time.BusinessClock;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * On every start: registers or updates the gateway OAuth2 client from external config (the secret
 * is never in the repository). On first start only: creates the bootstrap admin when no user exists.
 */
@Component
class StartupBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupBootstrap.class);

    private final IdentityProperties properties;
    private final RegisteredClientRepository clients;
    private final PasswordEncoder encoder;
    private final AppUserRepository users;
    private final RoleRepository roles;
    private final UserRoleScopeRepository scopes;
    private final BusinessClock clock;

    StartupBootstrap(IdentityProperties properties, RegisteredClientRepository clients, PasswordEncoder encoder,
            AppUserRepository users, RoleRepository roles, UserRoleScopeRepository scopes, BusinessClock clock) {
        this.properties = properties;
        this.clients = clients;
        this.encoder = encoder;
        this.users = users;
        this.roles = roles;
        this.scopes = scopes;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        registerGatewayClient();
        createBootstrapAdmin();
    }

    private void registerGatewayClient() {
        IdentityProperties.GatewayClient gw = properties.gatewayClient();
        if (gw == null || gw.clientSecret() == null || gw.clientSecret().isBlank() || gw.redirectUris() == null) {
            throw new IllegalStateException("tre.identity.gateway-client.client-secret and redirect-uris must be configured");
        }
        if (gw.clientSecret().length() < 24) {
            throw new IllegalStateException("tre.identity.gateway-client.client-secret must be at least 24 characters");
        }
        RegisteredClient existing = clients.findByClientId(gw.clientId());
        RegisteredClient.Builder builder = existing == null
                ? RegisteredClient.withId(UUID.randomUUID().toString()).clientId(gw.clientId())
                : RegisteredClient.from(existing);
        Duration access = properties.tokens().accessTokenTtl();
        Duration refresh = properties.tokens().refreshTokenTtl();
        RegisteredClient client = builder
                .clientName("TRE API gateway (BFF)")
                .clientSecret(encoder.encode(gw.clientSecret()))
                .clientAuthenticationMethods(m -> {
                    m.clear();
                    m.add(ClientAuthenticationMethod.CLIENT_SECRET_BASIC);
                })
                .authorizationGrantTypes(g -> {
                    g.clear();
                    g.add(AuthorizationGrantType.AUTHORIZATION_CODE);
                    g.add(AuthorizationGrantType.REFRESH_TOKEN);
                })
                .redirectUris(r -> {
                    r.clear();
                    r.addAll(gw.redirectUris());
                })
                .postLogoutRedirectUris(r -> {
                    r.clear();
                    if (gw.postLogoutRedirectUris() != null) {
                        r.addAll(gw.postLogoutRedirectUris());
                    }
                })
                .scopes(s -> {
                    s.clear();
                    s.add(OidcScopes.OPENID);
                    s.add(OidcScopes.PROFILE);
                })
                .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(false).build())
                .tokenSettings(TokenSettings.builder()
                        .accessTokenTimeToLive(access)
                        .refreshTokenTimeToLive(refresh)
                        .reuseRefreshTokens(false)
                        .idTokenSignatureAlgorithm(SignatureAlgorithm.RS256)
                        .build())
                .build();
        clients.save(client);
        log.info("event.action=client.registered clientId={} redirectUris={}", gw.clientId(), gw.redirectUris());
    }

    private void createBootstrapAdmin() {
        if (users.count() > 0) {
            return;
        }
        IdentityProperties.BootstrapAdmin admin = properties.bootstrapAdmin();
        if (admin.password() == null || admin.password().isBlank()) {
            log.warn("event.action=bootstrap-admin.skipped No users exist. Set TRE_BOOTSTRAP_ADMIN_PASSWORD once and restart"
                    + " to create the first administrator.");
            return;
        }
        AppUser user = new AppUser(admin.username(), "Administrator", encoder.encode(admin.password()), "system");
        user.setMustChangePassword(true);
        users.save(user);
        Long roleId = roles.findByCode("ADMIN").orElseThrow().getId();
        scopes.save(new UserRoleScope(user.getId(), roleId, 0L, clock.businessDate(), null, "system"));
        log.warn("event.action=bootstrap-admin.created username={} The password must be changed at first login;"
                + " remove TRE_BOOTSTRAP_ADMIN_PASSWORD from the configuration now.", admin.username());
    }
}
