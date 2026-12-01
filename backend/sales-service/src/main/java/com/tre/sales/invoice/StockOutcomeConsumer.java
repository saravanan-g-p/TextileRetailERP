package com.tre.sales.invoice;

import com.tre.commons.messaging.EventEnvelope;
import com.tre.commons.messaging.EventReader;
import com.tre.commons.messaging.ProcessedEventGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inventory's answer to sales.invoice-posted. stock-issued sets ISSUED (only from PENDING); sale-issue-failed sets
 * EXCEPTION whatever arrived first, because one failed line makes the invoice an exception for the branch manager.
 * stock-received answers returns (sourceType SALE_RETURN: the return's stock is POSTED) and voids (SALE_VOID: the
 * invoice's stock is REVERSED); receipts of other sources are not for sales and are skipped.
 */
@Component
class StockOutcomeConsumer {

    static final String ISSUED_TOPIC = "tre.inventory.stock-issued.v1";
    static final String FAILED_TOPIC = "tre.inventory.sale-issue-failed.v1";
    static final String RECEIVED_TOPIC = "tre.inventory.stock-received.v1";
    private static final Logger log = LoggerFactory.getLogger(StockOutcomeConsumer.class);
    private static final String CONSUMER = "sales.stock-outcome";

    private final JdbcClient jdbc;
    private final EventReader reader;
    private final ProcessedEventGuard guard;

    StockOutcomeConsumer(JdbcClient jdbc, EventReader reader, ProcessedEventGuard guard) {
        this.jdbc = jdbc;
        this.reader = reader;
        this.guard = guard;
    }

    @KafkaListener(topics = ISSUED_TOPIC, groupId = "${spring.application.name}.stock-outcome")
    @Transactional
    public void onIssued(String value) {
        EventEnvelope event = reader.read(value);
        if (!"SALE".equals(event.payload().path("sourceType").asString(null)) || !event.payload().hasNonNull("sourceId")
                || !guard.firstDelivery(CONSUMER, event)) {
            return;
        }
        long invoiceId = event.payload().get("sourceId").asLong();
        int rows = jdbc.sql("UPDATE sales_invoice SET stock_status='ISSUED', version=version+1 WHERE id=? AND stock_status='PENDING'")
                .param(invoiceId).update();
        log.info("event.action=invoice.stock-issued invoiceId={} updated={}", invoiceId, rows);
    }

    @KafkaListener(topics = FAILED_TOPIC, groupId = "${spring.application.name}.stock-outcome")
    @Transactional
    public void onFailed(String value) {
        EventEnvelope event = reader.read(value);
        if (!event.payload().hasNonNull("invoiceId") || !guard.firstDelivery(CONSUMER, event)) {
            return;
        }
        long invoiceId = event.payload().get("invoiceId").asLong();
        int rows = jdbc.sql("UPDATE sales_invoice SET stock_status='EXCEPTION', version=version+1 WHERE id=? AND stock_status IN ('PENDING','ISSUED')")
                .param(invoiceId).update();
        log.warn("event.action=invoice.stock-exception invoiceId={} updated={} reason={}", invoiceId, rows,
                event.payload().path("reasonCode").asString(""));
    }

    @KafkaListener(topics = RECEIVED_TOPIC, groupId = "${spring.application.name}.stock-received")
    @Transactional
    public void onReceived(String value) {
        EventEnvelope event = reader.read(value);
        String type = event.payload().path("sourceType").asString("");
        if (!("SALE_RETURN".equals(type) || "SALE_VOID".equals(type)) || !event.payload().hasNonNull("sourceId")
                || !guard.firstDelivery(CONSUMER + "-received", event)) {
            return;
        }
        long id = event.payload().get("sourceId").asLong();
        int rows = "SALE_RETURN".equals(type)
                ? jdbc.sql("UPDATE sales_return SET stock_status='POSTED', version=version+1 WHERE id=? AND stock_status='PENDING'").param(id).update()
                : jdbc.sql("UPDATE sales_invoice SET stock_status='REVERSED', version=version+1 WHERE id=? AND status='VOIDED'").param(id).update();
        log.info("event.action=stock-received sourceType={} id={} updated={}", type, id, rows);
    }
}
