package com.tre.inventory.variant;

import com.tre.commons.messaging.EventEnvelope;
import com.tre.commons.messaging.EventReader;
import java.util.List;
import java.util.Map;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Keeps {@code ref_variant} in sync with catalog.variant-changed (a compacted full-snapshot topic). Upserts are
 * idempotent, so a replay simply rewrites the same values; an empty copy is rebuilt from the start of the topic.
 */
@Component
class VariantConsumer implements ConsumerSeekAware {

    static final String TOPIC = "tre.catalog.variant-changed.v1";
    private static final Logger log = LoggerFactory.getLogger(VariantConsumer.class);

    private final JdbcClient jdbc;
    private final EventReader reader;

    VariantConsumer(JdbcClient jdbc, EventReader reader) {
        this.jdbc = jdbc;
        this.reader = reader;
    }

    @Override
    public void onPartitionsAssigned(Map<TopicPartition, Long> assignments, ConsumerSeekCallback callback) {
        long rows = jdbc.sql("SELECT COUNT(*) FROM ref_variant").query(Long.class).single();
        if (rows == 0) {
            List<TopicPartition> parts = List.copyOf(assignments.keySet());
            log.info("event.action=ref-variant.replay-from-start partitions={}", parts);
            callback.seekToBeginning(parts);
        }
    }

    @KafkaListener(topics = TOPIC, groupId = "${spring.application.name}.ref-variant", properties = "auto.offset.reset=earliest")
    @Transactional
    public void onVariantChanged(String value) {
        EventEnvelope e = reader.read(value);
        JsonNode p = e.payload();
        jdbc.sql("INSERT INTO ref_variant (variant_id, product_id, sku_code, stock_uom_code, uom_decimals, tracking_type, category_code,"
                        + " active, source_event_id) VALUES (?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE product_id=VALUES(product_id),"
                        + " sku_code=VALUES(sku_code), stock_uom_code=VALUES(stock_uom_code), uom_decimals=VALUES(uom_decimals),"
                        + " tracking_type=VALUES(tracking_type), category_code=VALUES(category_code), active=VALUES(active),"
                        + " source_event_id=VALUES(source_event_id), refreshed_at=CURRENT_TIMESTAMP(6)")
                .params(p.get("variantId").asLong(), p.get("productId").asLong(), p.get("skuCode").asString(), p.get("stockUom").asString(),
                        p.get("uomDecimals").asInt(), p.get("trackingType").asString(), p.get("categoryCode").asString(),
                        p.get("active").asBoolean(), e.eventId())
                .update();
    }
}
