package com.tre.purchase.receipt;

import com.tre.commons.messaging.EventEnvelope;
import com.tre.commons.messaging.EventReader;
import com.tre.commons.messaging.ProcessedEventGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Outcome of the stock posting done by inventory-service for a GRN (Saga A, architecture 03).
 * Contract: payload {@code {sourceType: "GRN", sourceId: <grn id>, reason?: text}}. Other source types are ignored.
 */
@Component
class StockResultConsumer {

    static final String RECEIVED_TOPIC = "tre.inventory.stock-received.v1";
    static final String REJECTED_TOPIC = "tre.inventory.stock-receipt-rejected.v1";
    private static final Logger log = LoggerFactory.getLogger(StockResultConsumer.class);
    private static final String CONSUMER = "purchase.stock-result";

    private final JdbcClient jdbc;
    private final EventReader reader;
    private final ProcessedEventGuard guard;

    StockResultConsumer(JdbcClient jdbc, EventReader reader, ProcessedEventGuard guard) {
        this.jdbc = jdbc;
        this.reader = reader;
        this.guard = guard;
    }

    @KafkaListener(topics = RECEIVED_TOPIC, groupId = "${spring.application.name}.stock-result")
    @Transactional
    public void onReceived(String value) {
        EventEnvelope event = reader.read(value);
        Long grnId = grnId(event.payload());
        if (grnId == null || !guard.firstDelivery(CONSUMER, event)) {
            return;
        }
        int rows = jdbc.sql("UPDATE goods_receipt SET stock_status='POSTED', stock_error=NULL, version=version+1"
                + " WHERE id=? AND stock_status IN ('PENDING','FAILED')").param(grnId).update();
        log.info("event.action=grn.stock-posted grnId={} updated={}", grnId, rows);
    }

    @KafkaListener(topics = REJECTED_TOPIC, groupId = "${spring.application.name}.stock-result")
    @Transactional
    public void onRejected(String value) {
        EventEnvelope event = reader.read(value);
        Long grnId = grnId(event.payload());
        if (grnId == null || !guard.firstDelivery(CONSUMER, event)) {
            return;
        }
        String reason = event.payload().path("reason").asString("Rejected by inventory");
        if (reason.length() > 500) {
            reason = reason.substring(0, 500);
        }
        int rows = jdbc.sql("UPDATE goods_receipt SET stock_status='FAILED', stock_error=?, version=version+1"
                + " WHERE id=? AND stock_status='PENDING'").params(reason, grnId).update();
        log.warn("event.action=grn.stock-rejected grnId={} updated={} reason={}", grnId, rows, reason);
    }

    private static Long grnId(JsonNode p) {
        if (!"GRN".equals(p.path("sourceType").asString(null)) || !p.hasNonNull("sourceId")) {
            return null;
        }
        return p.get("sourceId").asLong();
    }
}
