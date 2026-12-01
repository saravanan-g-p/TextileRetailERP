package com.tre.commons.outbox;

import com.tre.commons.security.CurrentUser;
import com.tre.commons.web.CorrelationId;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes an event to {@code outbox_event} in the caller's transaction (DEC-T08). The relay publishes
 * it to Kafka after commit. Topic naming: {@code tre.<event-type>.v<version>}.
 *
 * <p>Envelope: {@code {eventId, eventType, eventVersion, occurredAt, producer, correlationId, actorId, payload}}.
 */
public class OutboxWriter {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final String producer;

    public OutboxWriter(JdbcTemplate jdbc, ObjectMapper mapper, Clock clock, String producer) {
        this.jdbc = jdbc;
        this.mapper = eventMapper(mapper);
        this.clock = clock;
        this.producer = producer;
    }

    /**
     * Money and quantities travel as decimal strings ("2450.00", "2.500") so no consumer ever rounds through a
     * binary float (architecture 03, section 1).
     */
    static ObjectMapper eventMapper(ObjectMapper base) {
        return ((tools.jackson.databind.json.JsonMapper) base).rebuild()
                .withConfigOverride(java.math.BigDecimal.class, o -> o.setFormat(
                        com.fasterxml.jackson.annotation.JsonFormat.Value.forShape(com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING)))
                .build();
    }

    public static String topicFor(String eventType, int version) {
        return "tre." + eventType + ".v" + version;
    }

    /** Must run inside a transaction: an event without its business change (or the reverse) is impossible. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String publish(String eventType, int version, String aggregateType, String aggregateId, String messageKey,
            Object payload) {
        String eventId = UUID.randomUUID().toString();
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId);
        envelope.put("eventType", eventType);
        envelope.put("eventVersion", version);
        envelope.put("occurredAt", Instant.now(clock).toString());
        envelope.put("producer", producer);
        envelope.put("correlationId", CorrelationId.current());
        envelope.put("actorId", CurrentUser.id());
        envelope.put("payload", payload);
        jdbc.update("INSERT INTO outbox_event (event_id, event_type, event_version, topic, message_key, aggregate_type,"
                        + " aggregate_id, payload) VALUES (?,?,?,?,?,?,?,?)",
                eventId, eventType, version, topicFor(eventType, version), messageKey, aggregateType, aggregateId,
                mapper.writeValueAsString(envelope));
        return eventId;
    }
}
