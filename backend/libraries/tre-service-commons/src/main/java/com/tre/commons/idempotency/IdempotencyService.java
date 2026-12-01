package com.tre.commons.idempotency;

import com.tre.commons.error.BusinessException;
import com.tre.commons.security.CurrentUser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Idempotency-Key replay for command endpoints (DEC-T15).
 *
 * <p>Protocol:
 * <ol>
 *   <li>Claim the key in its own committed transaction (row IN_PROGRESS). A second request with the
 *       same key now sees the row: same body + COMPLETED replays the stored response; same body +
 *       IN_PROGRESS returns 409; different body returns 422.</li>
 *   <li>Run the command and mark the row COMPLETED with the response in <b>one</b> transaction, so a
 *       committed document always has its completed key.</li>
 *   <li>If the command fails, the claim is removed so the client can retry with the same key. If the
 *       process dies in between, the business transaction rolled back, so a stale IN_PROGRESS claim
 *       (older than {@code staleAfter}) can safely be taken over.</li>
 * </ol>
 */
public class IdempotencyService {

    public static final String HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";
    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate requiresNew;
    private final TransactionTemplate required;
    private final ObjectMapper canonicalMapper;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Duration retention;
    private final Duration staleAfter;

    public IdempotencyService(JdbcTemplate jdbc, PlatformTransactionManager txManager, ObjectMapper mapper, Clock clock,
            Duration retention, Duration staleAfter) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.canonicalMapper = ((JsonMapper) mapper).rebuild()
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .build();
        this.clock = clock;
        this.retention = retention;
        this.staleAfter = staleAfter;
        this.requiresNew = new TransactionTemplate(txManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.required = new TransactionTemplate(txManager);
    }

    /**
     * Runs {@code command} once per key. The command runs inside a transaction opened here.
     *
     * @param status HTTP status to return on first execution (e.g. 201)
     */
    public <T> ResponseEntity<T> execute(String key, String operation, Object request, HttpStatus status,
            Class<T> responseType, Supplier<T> command) {
        UUID uuid = parseKey(key);
        String hash = hash(request);
        String actor = CurrentUser.id();
        ResponseEntity<T> replay = claimOrReplay(uuid.toString(), operation, hash, actor, responseType);
        if (replay != null) {
            return replay;
        }
        try {
            T result = required.execute(tx -> {
                T value = command.get();
                jdbc.update("UPDATE idempotency_record SET status='COMPLETED', response_status=?, response_body=?"
                                + " WHERE idem_key=? AND operation=?",
                        status.value(), mapper.writeValueAsString(value), uuid.toString(), operation);
                return value;
            });
            return ResponseEntity.status(status).body(result);
        } catch (RuntimeException e) {
            requiresNew.executeWithoutResult(tx -> jdbc.update(
                    "DELETE FROM idempotency_record WHERE idem_key=? AND operation=? AND status='IN_PROGRESS'",
                    uuid.toString(), operation));
            throw e;
        }
    }

    private <T> ResponseEntity<T> claimOrReplay(String key, String operation, String hash, String actor,
            Class<T> responseType) {
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        try {
            requiresNew.executeWithoutResult(tx -> jdbc.update(
                    "INSERT INTO idempotency_record (idem_key, operation, request_hash, actor_id, status, created_at, expires_at)"
                            + " VALUES (?,?,?,?, 'IN_PROGRESS', ?, ?)",
                    key, operation, hash, actor, Timestamp.valueOf(now), Timestamp.valueOf(now.plus(retention))));
            return null;
        } catch (DuplicateKeyException duplicate) {
            return requiresNew.execute(tx -> {
                List<Existing> rows = jdbc.query(
                        "SELECT request_hash, status, response_status, response_body, created_at FROM idempotency_record"
                                + " WHERE idem_key=? AND operation=? FOR UPDATE",
                        (rs, i) -> new Existing(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4),
                                rs.getTimestamp(5).toLocalDateTime()),
                        key, operation);
                if (rows.isEmpty()) {
                    throw BusinessException.conflict("IDEM-409-IN-PROGRESS", "The same request is being processed. Retry shortly.");
                }
                Existing existing = rows.getFirst();
                if (!existing.hash().equals(hash)) {
                    throw BusinessException.unprocessable("IDEM-422-KEY-REUSED",
                            "This Idempotency-Key was already used for a different request.");
                }
                if ("COMPLETED".equals(existing.status())) {
                    log.info("event.action=idempotency.replayed operation={}", operation);
                    T body = existing.body() == null ? null : mapper.readValue(existing.body(), responseType);
                    return ResponseEntity.status(existing.responseStatus()).header(REPLAYED_HEADER, "true").body(body);
                }
                if (existing.createdAt().isBefore(now.minus(staleAfter))) {
                    // Business transaction of the earlier attempt never committed; take the claim over.
                    jdbc.update("UPDATE idempotency_record SET created_at=?, actor_id=? WHERE idem_key=? AND operation=?",
                            Timestamp.valueOf(now), actor, key, operation);
                    return null;
                }
                throw BusinessException.conflict("IDEM-409-IN-PROGRESS", "The same request is being processed. Retry shortly.");
            });
        }
    }

    static UUID parseKey(String key) {
        if (key == null || key.isBlank()) {
            throw BusinessException.badRequest("IDEM-400-KEY-MISSING", "Idempotency-Key header is required.");
        }
        try {
            return UUID.fromString(key.trim());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("IDEM-400-KEY", "Idempotency-Key must be a UUID.");
        }
    }

    String hash(Object request) {
        try {
            JsonNode tree = canonicalMapper.valueToTree(request);
            byte[] bytes = canonicalMapper.writeValueAsString(tree).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Hourly clean-up of expired keys. */
    @Scheduled(fixedDelayString = "${tre.idempotency.cleanup-interval:PT1H}", initialDelayString = "PT5M")
    public void purgeExpired() {
        int removed = jdbc.update("DELETE FROM idempotency_record WHERE expires_at < ? LIMIT 5000",
                Timestamp.valueOf(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)));
        if (removed > 0) {
            log.info("event.action=idempotency.purged count={}", removed);
        }
    }

    private record Existing(String hash, String status, int responseStatus, String body, LocalDateTime createdAt) {
    }

}
