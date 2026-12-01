package com.tre.gateway;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/**
 * Gateway as OAuth2 BFF (DEC-T06): the browser only ever holds the HttpOnly session cookie and the
 * XSRF-TOKEN cookie. Access tokens stay in the server-side session and are relayed to services.
 */
@Configuration(proxyBeanMethods = false)
@org.springframework.boot.context.properties.EnableConfigurationProperties(LazyClientRegistrationRepository.OidcClientProperties.class)
class SecurityConfig {

    @Bean
    ClientRegistrationRepository clientRegistrationRepository(LazyClientRegistrationRepository.OidcClientProperties properties) {
        return new LazyClientRegistrationRepository(properties);
    }

    @Bean
    SecurityFilterChain gatewaySecurity(HttpSecurity http, ClientRegistrationRepository registrations,
            GatewayProperties properties) throws Exception {
        DefaultOAuth2AuthorizationRequestResolver resolver =
                new DefaultOAuth2AuthorizationRequestResolver(registrations, "/oauth2/authorization");
        resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());

        OidcClientInitiatedLogoutSuccessHandler logoutSuccess = new OidcClientInitiatedLogoutSuccessHandler(registrations);
        logoutSuccess.setPostLogoutRedirectUri("{baseUrl}" + properties.postLogoutPath());

        http
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        // Static frontends are public files; the shell asks /api/session/me and starts login on 401.
                        .anyRequest().permitAll())
                .oauth2Login(o -> o
                        .authorizationEndpoint(e -> e.authorizationRequestResolver(resolver))
                        .defaultSuccessUrl("/", false))
                .oauth2Client(c -> { })
                .logout(l -> l.logoutUrl("/logout").logoutSuccessHandler(logoutSuccess)
                        .deleteCookies("SESSION", "XSRF-TOKEN"))
                .addFilterBefore(new RateLimitFilter(properties), OAuth2AuthorizationRequestRedirectFilter.class)
                .csrf(c -> c.spa())
                .exceptionHandling(e -> e.defaultAuthenticationEntryPointFor(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                        PathPatternRequestMatcher.pathPattern("/api/**")))
                .headers(h -> h
                        .contentSecurityPolicy(c -> c.policyDirectives(properties.contentSecurityPolicy()))
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        .frameOptions(f -> f.deny()));
        return http.build();
    }
}
