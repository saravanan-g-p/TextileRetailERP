package com.tre.commons.reference;

import com.tre.commons.messaging.EventEnvelope;
import com.tre.commons.messaging.EventReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Keeps {@code ref_location} and {@code ref_setting} in sync with organization-service events.
 * Upserts of full snapshots are idempotent, so no duplicate guard is used: a redelivery or a replay from the
 * start of the compacted topic simply rewrites the same values in the original order.
 */
public class ReferenceDataConsumer implements org.springframework.kafka.listener.ConsumerSeekAware {

    private static final Logger log = LoggerFactory.getLogger(ReferenceDataConsumer.class);
    static final String CONSUMER = "reference-data";

    private final JdbcTemplate jdbc;
    private final EventReader reader;

    public ReferenceDataConsumer(JdbcTemplate jdbc, EventReader reader) {
        this.jdbc = jdbc;
        this.reader = reader;
    }

    /**
     * A copy that is empty (new install, restored or recreated schema) is rebuilt from the start of the compacted
     * topic, even though the consumer group already committed offsets. Upserts make the replay harmless.
     */
    @Override
    public void onPartitionsAssigned(java.util.Map<org.apache.kafka.common.TopicPartition, Long> assignments,
            ConsumerSeekCallback callback) {
        boolean noLocations = count("ref_location") == 0;
        boolean noSettings = count("ref_setting") == 0;
        java.util.List<org.apache.kafka.common.TopicPartition> replay = assignments.keySet().stream()
                .filter(tp -> (noLocations && tp.topic().contains("location-changed")) || (noSettings && tp.topic().contains("setting-changed")))
                .toList();
        if (!replay.isEmpty()) {
            log.info("event.action=reference.replay-from-start partitions={}", replay);
            callback.seekToBeginning(replay);
        }
    }

    private int count(String table) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        return n == null ? 0 : n;
    }

    @KafkaListener(topics = "tre.organization.location-changed.v1", groupId = "${spring.application.name}.reference-data",
            properties = "auto.offset.reset=earliest")
    @Transactional
    public void onLocationChanged(String value) {
        EventEnvelope event = reader.read(value);
        JsonNode p = event.payload();
        jdbc.update("INSERT INTO ref_location (location_id, code, name, location_type, state_code, gstin, stock_holding, active,"
                        + " source_event_id) VALUES (?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE code=VALUES(code), name=VALUES(name),"
                        + " location_type=VALUES(location_type), state_code=VALUES(state_code), gstin=VALUES(gstin),"
                        + " stock_holding=VALUES(stock_holding), active=VALUES(active), source_event_id=VALUES(source_event_id),"
                        + " refreshed_at=CURRENT_TIMESTAMP(6)",
                p.get("locationId").asLong(), p.get("code").asString(), p.get("name").asString(),
                p.get("locationType").asString(), text(p, "stateCode"), text(p, "gstin"),
                p.get("stockHolding").asBoolean(), "ACTIVE".equals(p.get("status").asString()), event.eventId());
        log.info("event.action=reference.location-updated locationId={}", p.get("locationId").asLong());
    }

    @KafkaListener(topics = "tre.organization.setting-changed.v1", groupId = "${spring.application.name}.reference-data",
            properties = "auto.offset.reset=earliest")
    @Transactional
    public void onSettingChanged(String value) {
        EventEnvelope event = reader.read(value);
        JsonNode p = event.payload();
        jdbc.update("INSERT INTO ref_setting (setting_key, scope_type, scope_ref, effective_from, effective_to, value_json,"
                        + " source_event_id) VALUES (?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE effective_to=VALUES(effective_to),"
                        + " value_json=VALUES(value_json), source_event_id=VALUES(source_event_id), refreshed_at=CURRENT_TIMESTAMP(6)",
                p.get("settingKey").asString(), p.get("scopeType").asString(), p.get("scopeRef").asString(),
                p.get("effectiveFrom").asString(), text(p, "effectiveTo"), p.get("value").toString(), event.eventId());
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asString();
    }
}
