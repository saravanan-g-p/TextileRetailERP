package com.tre.commons.messaging;

import com.tre.commons.web.CorrelationId;
import tools.jackson.databind.ObjectMapper;

/** Parses Kafka record values into envelopes and restores the correlation id for logging. */
public class EventReader {

    private final ObjectMapper mapper;

    public EventReader(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public EventEnvelope read(String value) {
        EventEnvelope envelope = mapper.readValue(value, EventEnvelope.class);
        if (envelope.eventId() == null || envelope.eventType() == null || envelope.payload() == null) {
            throw new IllegalArgumentException("Not a TRE event envelope");
        }
        if (envelope.correlationId() != null) {
            CorrelationId.set(CorrelationId.accept(envelope.correlationId()));
        }
        return envelope;
    }

    public <T> T payload(EventEnvelope envelope, Class<T> type) {
        return mapper.treeToValue(envelope.payload(), type);
    }
}
