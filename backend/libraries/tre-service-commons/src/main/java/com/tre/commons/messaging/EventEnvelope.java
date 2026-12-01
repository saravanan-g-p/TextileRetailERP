package com.tre.commons.messaging;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.databind.JsonNode;

/** The envelope written by {@link com.tre.commons.outbox.OutboxWriter}; consumers read the typed payload from it. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EventEnvelope(String eventId, String eventType, int eventVersion, String occurredAt, String producer,
        String correlationId, String actorId, JsonNode payload) {
}
