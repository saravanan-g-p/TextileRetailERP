package com.tre.inventory.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param topicPartitions partitions for inventory topics
 * @param topicReplicas replication factor (1 for a single on-premise broker)
 * @param reservationTtl default life of a reservation when the caller does not ask for one (BR-INV-03)
 * @param reservationMaxTtl longest life a caller may ask for (vendor returns use up to 24 h)
 * @param expiryInterval how often expired reservations are released
 * @param adjustmentReasons reason codes accepted on stock adjustments (mirror of organization reason_code group ADJUSTMENT)
 * @param adjustmentReasonsWithoutText reasons that do not need an explanation
 */
@ConfigurationProperties("tre.inventory")
public record InventoryProperties(
        @DefaultValue("6") int topicPartitions,
        @DefaultValue("1") short topicReplicas,
        @DefaultValue("PT30M") Duration reservationTtl,
        @DefaultValue("PT24H") Duration reservationMaxTtl,
        @DefaultValue("PT1M") Duration expiryInterval,
        @DefaultValue({"DAMAGE", "THEFT", "MEASUREMENT", "DATA_CORRECTION", "RETURN_POSTING_FAILED"}) java.util.List<String> adjustmentReasons,
        @DefaultValue("MEASUREMENT") java.util.List<String> adjustmentReasonsWithoutText) {
}
