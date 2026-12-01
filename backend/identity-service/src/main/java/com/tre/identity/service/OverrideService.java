package com.tre.identity.service;

import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.security.TreClaims;
import com.tre.identity.config.IdentityProperties;
import com.tre.identity.config.SigningKeyConfig;
import com.tre.identity.security.UserClaims;
import com.tre.identity.security.UserClaimsService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AuthenticationEventPublisher;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * POS supervisor override (architecture 05 section 5). The supervisor types their own credentials
 * on the cashier's terminal; nothing is logged in there. The result is a signed token valid for
 * {@code tre.identity.override.ttl} (2 min), bound to action + reference + location + value.
 * Single use is enforced by sales-service (unique override grant id). Discount limits by role are
 * checked by sales-service from organization settings (the token carries the supervisor's roles).
 */
@Service
public class OverrideService {

    public static final String AUDIENCE = "tre-override";
    private static final Logger log = LoggerFactory.getLogger(OverrideService.class);
    private static final Map<String, String> PERMISSION_FOR_ACTION = Map.of(
            "LINE_DISCOUNT", "POS_DISCOUNT_OVERRIDE",
            "BILL_DISCOUNT", "POS_DISCOUNT_OVERRIDE",
            "INVOICE_VOID", "POS_VOID",
            "RETURN_WITHOUT_BILL", "POS_RETURN_EXCEPTION",
            "RETURN_OUTSIDE_WINDOW", "POS_RETURN_EXCEPTION",
            "CASH_REFUND_ABOVE_LIMIT", "POS_RETURN_EXCEPTION");

    public record OverrideRequest(String supervisorUsername, String supervisorPassword, String action,
            String referenceType, String referenceId, Long locationId, BigDecimal requestedValue, String reasonCode) {
    }

    public record OverrideResponse(String overrideToken, String grantId, String approvedBy, String approvedByName,
            Instant expiresAt) {
    }

    private final AuthenticationManager authenticationManager;
    private final UserClaimsService claimsService;
    private final JwtEncoder encoder;
    private final SigningKeyConfig.SigningKeys keys;
    private final IdentityProperties properties;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Map<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();

    public OverrideService(UserDetailsService userDetailsService, PasswordEncoder passwordEncoder,
            AuthenticationEventPublisher eventPublisher, UserClaimsService claimsService, JwtEncoder encoder,
            SigningKeyConfig.SigningKeys keys, IdentityProperties properties, JdbcTemplate jdbc, Clock clock) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        ProviderManager manager = new ProviderManager(provider);
        manager.setAuthenticationEventPublisher(eventPublisher);
        this.authenticationManager = manager;
        this.claimsService = claimsService;
        this.encoder = encoder;
        this.keys = keys;
        this.properties = properties;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('POS_BILL')")
    @Transactional
    public OverrideResponse grant(OverrideRequest req) {
        String requester = CurrentUser.id();
        throttle(requester);
        String permission = PERMISSION_FOR_ACTION.get(req.action());
        if (permission == null) {
            throw BusinessException.badRequest("IDN-400-OVERRIDE-ACTION", "Unknown override action " + req.action() + ".");
        }
        CurrentUser.requireLocation(req.locationId());
        String supervisor = req.supervisorUsername() == null ? "" : req.supervisorUsername().trim().toLowerCase(java.util.Locale.ROOT);
        if (supervisor.equals(requester)) {
            throw BusinessException.forbidden("IDN-403-OVERRIDE-SELF", "A supervisor cannot approve their own request.");
        }
        try {
            authenticationManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(supervisor,
                    req.supervisorPassword()));
        } catch (AuthenticationException e) {
            log.warn("event.action=override.denied reason=credentials requester={} action={}", requester, req.action());
            throw BusinessException.forbidden("IDN-403-OVERRIDE-CREDENTIALS", "Supervisor credentials were not accepted.");
        }
        UserClaims sup = claimsService.forUsername(supervisor);
        if (!sup.permissions().contains(permission)) {
            throw BusinessException.forbidden("IDN-403-OVERRIDE-PERMISSION", sup.displayName() + " cannot approve " + req.action() + ".");
        }
        if (!sup.locations().contains(TreClaims.ALL_LOCATIONS) && !sup.locations().contains(String.valueOf(req.locationId()))) {
            throw BusinessException.forbidden("IDN-403-OVERRIDE-LOCATION", sup.displayName() + " is not assigned to this location.");
        }
        Long requesterId = jdbc.queryForObject("SELECT id FROM app_user WHERE username=?", Long.class, requester);
        Instant now = clock.instant();
        Instant expires = now.plus(properties.override().ttl());
        String grantId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO override_grant (grant_id, action, reference_type, reference_id, location_id, requested_by_user_id,"
                        + " approved_by_user_id, approved_value, reason_code, issued_at, expires_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                grantId, req.action(), req.referenceType(), req.referenceId(), req.locationId(), requesterId, sup.userId(),
                req.requestedValue(), req.reasonCode(), Timestamp.valueOf(LocalDateTime.ofInstant(now, ZoneOffset.UTC)),
                Timestamp.valueOf(LocalDateTime.ofInstant(expires, ZoneOffset.UTC)));
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(properties.issuer())
                .subject(supervisor)
                .audience(java.util.List.of(AUDIENCE))
                .issuedAt(now)
                .expiresAt(expires)
                .id(grantId)
                .claim("act", req.action())
                .claim("ref_type", req.referenceType())
                .claim("ref_id", req.referenceId())
                .claim("loc", req.locationId())
                .claim("req", requester)
                .claim("reason", req.reasonCode())
                .claim(TreClaims.ROLES, sup.roles())
                .claim(TreClaims.NAME, sup.displayName());
        if (req.requestedValue() != null) {
            claims.claim("val", req.requestedValue().toPlainString());
        }
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(keys.activeKeyId()).type("override+jwt").build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
        log.info("event.action=override.granted grantId={} action={} supervisor={} requester={}", grantId, req.action(),
                supervisor, requester);
        return new OverrideResponse(token, grantId, supervisor, sup.displayName(), expires);
    }

    /** At most N override attempts per requester per minute (architecture 08 section 4). */
    private void throttle(String requester) {
        Instant now = clock.instant();
        Deque<Instant> window = attempts.computeIfAbsent(requester, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst().isBefore(now.minusSeconds(60))) {
                window.pollFirst();
            }
            if (window.size() >= properties.override().maxPerMinutePerRequester()) {
                throw new BusinessException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "IDN-429-OVERRIDE",
                        "Too many override attempts. Wait a minute.");
            }
            window.addLast(now);
        }
    }
}
