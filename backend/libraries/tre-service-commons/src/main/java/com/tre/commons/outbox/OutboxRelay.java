package com.tre.commons.outbox;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Polls PENDING outbox rows and publishes them in id order. Rows are claimed with
 * {@code FOR UPDATE SKIP LOCKED}, so two instances of a service never send the same row at the same
 * time. Delivery is at-least-once; consumers deduplicate with {@code processed_event}.
 * On the first failure the batch stops, so per-key ordering is kept.
 */
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final KafkaTemplate<String, String> kafka;
    private final Clock clock;
    private final int batchSize;
    private final Duration sendTimeout;
    private final AtomicLong oldestPendingAgeSeconds = new AtomicLong();
    /** Consecutive failed sends; drives an exponential back-off (1 s doubling to 30 s) while Kafka is unreachable. */
    private final java.util.concurrent.atomic.AtomicInteger consecutiveFailures = new java.util.concurrent.atomic.AtomicInteger();
    private volatile java.time.Instant pausedUntil = java.time.Instant.EPOCH;
    static final Duration MAX_BACKOFF = Duration.ofSeconds(30);

    public OutboxRelay(JdbcTemplate jdbc, TransactionTemplate tx, KafkaTemplate<String, String> kafka, Clock clock,
            int batchSize, Duration sendTimeout) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.kafka = kafka;
        this.clock = clock;
        this.batchSize = batchSize;
        this.sendTimeout = sendTimeout;
    }

    @Scheduled(fixedDelayString = "${tre.outbox.relay.interval:PT0.5S}", initialDelayString = "${tre.outbox.relay.initial-delay:PT5S}")
    public void relay() {
        if (clock.instant().isBefore(pausedUntil)) {
            return;
        }
        int sent;
        do {
            sent = relayBatch();
        } while (sent == batchSize);
    }

    /** Returns the number of rows published. */
    public int relayBatch() {
        boolean[] failed = {false};
        Integer count = tx.execute(status -> {
            List<Row> rows = jdbc.query("SELECT id, event_id, event_type, topic, message_key, payload FROM outbox_event"
                            + " WHERE status='PENDING' ORDER BY id LIMIT ? FOR UPDATE SKIP LOCKED",
                    (rs, i) -> new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                            rs.getString(6)),
                    batchSize);
            int ok = 0;
            for (Row row : rows) {
                try {
                    ProducerRecord<String, String> record = new ProducerRecord<>(row.topic(), row.key(), row.payload());
                    record.headers().add("eventId", row.eventId().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    record.headers().add("eventType", row.eventType().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    kafka.send(record).get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
                    jdbc.update("UPDATE outbox_event SET status='SENT', sent_at=?, attempts=attempts+1 WHERE id=?",
                            Timestamp.valueOf(nowUtc()), row.id());
                    ok++;
                } catch (Exception e) {
                    if (e instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    String msg = String.valueOf(e.getMessage());
                    jdbc.update("UPDATE outbox_event SET attempts=attempts+1, last_error=? WHERE id=?",
                            msg.length() > 1000 ? msg.substring(0, 1000) : msg, row.id());
                    int failures = consecutiveFailures.incrementAndGet();
                    Duration backoff = backoff(failures);
                    log.warn("event.action=outbox.send-failed eventId={} topic={} attempt={} retryIn={}s error={}", row.eventId(),
                            row.topic(), failures, backoff.toSeconds(), msg);
                    failed[0] = true;
                    break;
                }
            }
            return ok;
        });
        if (failed[0]) {
            pausedUntil = clock.instant().plus(backoff(consecutiveFailures.get()));
        } else if (count != null && count > 0) {
            consecutiveFailures.set(0);
        }
        updateLag();
        return count == null ? 0 : count;
    }

    static Duration backoff(int failures) {
        long seconds = 1L << Math.min(Math.max(failures - 1, 0), 5);
        return seconds >= MAX_BACKOFF.toSeconds() ? MAX_BACKOFF : Duration.ofSeconds(seconds);
    }

    /** Daily clean-up of rows sent more than {@code tre.outbox.retention} ago (default 7 days). */
    @Scheduled(cron = "${tre.outbox.cleanup-cron:0 30 2 * * *}", zone = "Asia/Kolkata")
    public void purgeSent() {
        jdbc.update("DELETE FROM outbox_event WHERE status='SENT' AND sent_at < ? LIMIT 50000",
                Timestamp.valueOf(nowUtc().minusDays(7)));
    }

    /** Age in seconds of the oldest PENDING row; used by the readiness indicator and metrics. */
    public long oldestPendingAgeSeconds() {
        return oldestPendingAgeSeconds.get();
    }

    private void updateLag() {
        Timestamp oldest = jdbc.queryForObject("SELECT MIN(created_at) FROM outbox_event WHERE status='PENDING'", Timestamp.class);
        oldestPendingAgeSeconds.set(oldest == null ? 0
                : Math.max(0, Duration.between(oldest.toLocalDateTime(), nowUtc()).toSeconds()));
    }

    private LocalDateTime nowUtc() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private record Row(long id, String eventId, String eventType, String topic, String key, String payload) {
    }
}
