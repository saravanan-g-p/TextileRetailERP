package com.tre.organization.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param republishOnStartup publish a full snapshot of locations and settings when the service starts, so a
 *        consumer that missed events (or a new service) converges without manual action
 * @param topicPartitions partitions for the compacted reference topics
 * @param topicReplicas replication factor; 1 for a single on-premise broker, 3 for a cluster
 */
@ConfigurationProperties("tre.organization")
public record OrganizationProperties(
        @DefaultValue("true") boolean republishOnStartup,
        @DefaultValue("3") int topicPartitions,
        @DefaultValue("1") short topicReplicas) {
}
