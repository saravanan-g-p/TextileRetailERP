package com.tre.catalog.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param republishOnStartup publish every variant, current price and tax rule set at startup (compacted topics)
 * @param topicPartitions partitions for catalog topics
 * @param topicReplicas replication factor (1 for a single on-premise broker)
 * @param internalBarcodePrefix two-digit GS1 restricted-circulation prefix (20 to 29) for generated EAN-13 codes
 */
@ConfigurationProperties("tre.catalog")
public record CatalogProperties(
        @DefaultValue("true") boolean republishOnStartup,
        @DefaultValue("6") int topicPartitions,
        @DefaultValue("1") short topicReplicas,
        @DefaultValue("20") String internalBarcodePrefix) {

    public CatalogProperties {
        if (!internalBarcodePrefix.matches("^2[0-9]$")) {
            throw new IllegalArgumentException("tre.catalog.internal-barcode-prefix must be 20 to 29 (GS1 in-store range)");
        }
    }
}
