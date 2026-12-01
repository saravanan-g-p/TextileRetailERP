package com.tre.inventory.sale;

import com.tre.commons.messaging.EventEnvelope;
import com.tre.commons.messaging.EventReader;
import com.tre.commons.messaging.ProcessedEventGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Sales events. Transient database failures propagate and the Kafka error handler retries; anything else that
 * keeps failing goes to the dead-letter topic and raises an alert (architecture 08).
 */
@Component
class SaleConsumers {

    private static final Logger log = LoggerFactory.getLogger(SaleConsumers.class);
    private final SalePosting posting;
    private final EventReader reader;
    private final ProcessedEventGuard guard;
    private final TransactionTemplate tx;

    private final SaleReturnPosting returns;

    SaleConsumers(SalePosting posting, SaleReturnPosting returns, EventReader reader, ProcessedEventGuard guard,
            PlatformTransactionManager txm) {
        this.posting = posting;
        this.returns = returns;
        this.reader = reader;
        this.guard = guard;
        this.tx = new TransactionTemplate(txm);
    }

    @KafkaListener(topics = "tre.sales.invoice-posted.v1", groupId = "${spring.application.name}.sale")
    public void onInvoicePosted(String value) {
        EventEnvelope event = reader.read(value);
        tx.executeWithoutResult(s -> {
            if (guard.firstDelivery("inventory.sale", event)) {
                posting.postInvoice(event);
            }
        });
    }

    /**
     * Contract: {@code {billId, reservationIds: [..]}}. Each reservation is released in its own short transaction
     * (keeps the global lock order); releasing twice is a no-op, so the guard is recorded last.
     */
    @KafkaListener(topics = "tre.sales.bill-abandoned.v1", groupId = "${spring.application.name}.bill-abandoned")
    public void onBillAbandoned(String value) {
        EventEnvelope event = reader.read(value);
        int released = 0;
        for (JsonNode id : event.payload().path("reservationIds")) {
            Boolean done = tx.execute(s -> posting.releaseForAbandonedBill(id.asLong()));
            if (Boolean.TRUE.equals(done)) {
                released++;
            }
        }
        tx.executeWithoutResult(s -> guard.firstDelivery("inventory.bill-abandoned", event));
        log.info("event.action=bill.reservations-released billId={} released={}", event.payload().path("billId").asLong(), released);
    }

    @KafkaListener(topics = "tre.sales.return-posted.v1", groupId = "${spring.application.name}.sale-return")
    public void onReturnPosted(String value) {
        EventEnvelope event = reader.read(value);
        tx.executeWithoutResult(s -> {
            if (guard.firstDelivery("inventory.sale-return", event)) {
                returns.postReturn(event);
            }
        });
    }

    @KafkaListener(topics = "tre.sales.invoice-voided.v1", groupId = "${spring.application.name}.sale-void")
    public void onInvoiceVoided(String value) {
        EventEnvelope event = reader.read(value);
        tx.executeWithoutResult(s -> {
            if (guard.firstDelivery("inventory.sale-void", event)) {
                returns.postVoid(event);
            }
        });
    }
}
