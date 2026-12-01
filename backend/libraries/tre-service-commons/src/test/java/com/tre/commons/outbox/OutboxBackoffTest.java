package com.tre.commons.outbox;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class OutboxBackoffTest {

    @Test
    void backoffDoublesAndCapsAtThirtySeconds() {
        assertEquals(Duration.ofSeconds(1), OutboxRelay.backoff(1));
        assertEquals(Duration.ofSeconds(2), OutboxRelay.backoff(2));
        assertEquals(Duration.ofSeconds(16), OutboxRelay.backoff(5));
        assertEquals(Duration.ofSeconds(30), OutboxRelay.backoff(6));
        assertEquals(Duration.ofSeconds(30), OutboxRelay.backoff(500));
    }
}
