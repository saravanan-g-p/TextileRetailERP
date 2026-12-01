package com.tre.commons.outbox;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

/** DOWN when the oldest unsent event is older than the threshold (alert rule in architecture 08 section 7). */
public class OutboxHealthIndicator implements HealthIndicator {

    private final OutboxRelay relay;
    private final long thresholdSeconds;

    public OutboxHealthIndicator(OutboxRelay relay, long thresholdSeconds) {
        this.relay = relay;
        this.thresholdSeconds = thresholdSeconds;
    }

    @Override
    public Health health() {
        long age = relay.oldestPendingAgeSeconds();
        Health.Builder builder = age > thresholdSeconds ? Health.down() : Health.up();
        return builder.withDetail("oldestPendingSeconds", age).withDetail("thresholdSeconds", thresholdSeconds).build();
    }
}
