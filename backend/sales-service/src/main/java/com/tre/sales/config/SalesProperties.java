package com.tre.sales.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param topicPartitions partitions for sales topics
 * @param topicReplicas replication factor (1 for a single on-premise broker)
 * @param abandonAfter a DRAFT bill with no activity for this long is abandoned by the clean-up job and its reservations
 *        are released (inventory also expires reservations on its own TTL, so this is the tidy-up, not the safety net)
 * @param abandonInterval how often the clean-up job runs
 * @param maxLinesPerBill upper bound on lines in one bill
 */
@ConfigurationProperties("tre.sales")
public record SalesProperties(
        @DefaultValue("6") int topicPartitions,
        @DefaultValue("1") short topicReplicas,
        @DefaultValue("PT60M") Duration abandonAfter,
        @DefaultValue("PT5M") Duration abandonInterval,
        @DefaultValue("200") int maxLinesPerBill) {

    public SalesProperties {
        if (maxLinesPerBill < 1 || maxLinesPerBill > 999) {
            throw new IllegalArgumentException("tre.sales.max-lines-per-bill must be 1 to 999");
        }
    }
}
