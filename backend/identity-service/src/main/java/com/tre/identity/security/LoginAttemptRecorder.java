package com.tre.identity.security;

import com.tre.identity.config.IdentityProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Records every login attempt and applies the lockout policy (BR-SEC-01): after
 * {@code max-failures} consecutive failures the account is locked for {@code lock-duration}.
 * Only username/password logins count; token requests are not user logins.
 */
@Component
public class LoginAttemptRecorder {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptRecorder.class);
    private final JdbcTemplate jdbc;
    private final IdentityProperties properties;
    private final Clock clock;

    public LoginAttemptRecorder(JdbcTemplate jdbc, IdentityProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    @EventListener
    @Transactional
    public void onSuccess(AuthenticationSuccessEvent event) {
        if (!(event.getAuthentication() instanceof UsernamePasswordAuthenticationToken)) {
            return;
        }
        String username = event.getAuthentication().getName();
        Timestamp now = Timestamp.valueOf(nowUtc());
        jdbc.update("UPDATE app_user SET failed_attempts=0, locked_until=NULL, last_login_at=?, updated_by=updated_by WHERE username=?",
                now, username);
        insert(username, true, null);
        log.info("event.action=login.succeeded user={}", username);
    }

    @EventListener
    @Transactional
    public void onFailure(AbstractAuthenticationFailureEvent event) {
        if (!(event.getAuthentication() instanceof UsernamePasswordAuthenticationToken)) {
            return;
        }
        String username = String.valueOf(event.getAuthentication().getName()).trim().toLowerCase(Locale.ROOT);
        if (username.length() > 60) {
            username = username.substring(0, 60);
        }
        String reason = event.getException().getClass().getSimpleName();
        jdbc.update("UPDATE app_user SET failed_attempts = failed_attempts + 1,"
                        + " locked_until = IF(failed_attempts + 1 >= ?, ?, locked_until) WHERE username=? AND status='ACTIVE'",
                properties.lockout().maxFailures(), Timestamp.valueOf(nowUtc().plus(properties.lockout().lockDuration())),
                username);
        insert(username, false, reason.length() > 40 ? reason.substring(0, 40) : reason);
        log.warn("event.action=login.failed user={} reason={}", username, reason);
    }

    private void insert(String username, boolean success, String reason) {
        String ip = null;
        String agent = null;
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest req = attrs.getRequest();
            ip = req.getRemoteAddr();
            agent = req.getHeader("User-Agent");
            if (agent != null && agent.length() > 300) {
                agent = agent.substring(0, 300);
            }
        }
        jdbc.update("INSERT INTO login_attempt (username, user_id, success, failure_reason, client_ip, user_agent)"
                + " VALUES (?, (SELECT id FROM app_user WHERE username=?), ?, ?, ?, ?)", username, username, success, reason, ip, agent);
    }

    private LocalDateTime nowUtc() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
