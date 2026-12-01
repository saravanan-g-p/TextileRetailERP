package com.tre.discovery;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Registry access needs HTTP basic credentials from external config
 * ({@code spring.security.user.name/password}); health is public for monitoring.
 * Bind the registry to the internal network only (architecture 02 section 2).
 */
@Configuration
class SecurityConfig {

    @Bean
    SecurityFilterChain registrySecurity(HttpSecurity http) throws Exception {
        http
                .csrf(c -> c.ignoringRequestMatchers("/eureka/**"))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/health/**", "/actuator/health", "/actuator/info").permitAll()
                        .anyRequest().authenticated())
                .httpBasic(Customizer.withDefaults());
        return http.build();
    }
}
