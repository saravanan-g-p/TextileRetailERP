package com.tre.commons.messaging;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Idempotent consumer: records (consumer, eventId) in {@code processed_event} in the same transaction
 * as the consumer's effect. Returns false for a duplicate delivery, which the consumer must then skip.
 */
public class ProcessedEventGuard {

    private final JdbcTemplate jdbc;

    public ProcessedEventGuard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean firstDelivery(String consumerName, EventEnvelope event) {
        int inserted = jdbc.update("INSERT IGNORE INTO processed_event (consumer_name, event_id, event_type) VALUES (?,?,?)",
                consumerName, event.eventId(), event.eventType());
        return inserted == 1;
    }
}
