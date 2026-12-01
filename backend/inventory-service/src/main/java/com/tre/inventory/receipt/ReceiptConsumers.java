package com.tre.inventory.receipt;

import com.tre.commons.error.BusinessException;
import com.tre.commons.messaging.EventEnvelope;
import com.tre.commons.messaging.EventReader;
import com.tre.commons.messaging.ProcessedEventGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * purchase.grn-posted and purchase.qc-completed. Transient failures (lock timeout, deadlock) propagate and are
 * retried by the Kafka error handler; a business failure on a GRN is answered with stock-receipt-rejected so the
 * purchase screen shows the reason (Saga A). A business failure on QC goes to the dead-letter topic.
 */
@Component
class ReceiptConsumers {

    private static final Logger log = LoggerFactory.getLogger(ReceiptConsumers.class);
    private final ReceiptPosting posting;
    private final EventReader reader;
    private final ProcessedEventGuard guard;
    private final TransactionTemplate tx;

    ReceiptConsumers(ReceiptPosting posting, EventReader reader, ProcessedEventGuard guard, PlatformTransactionManager txm) {
        this.posting = posting;
        this.reader = reader;
        this.guard = guard;
        this.tx = new TransactionTemplate(txm);
    }

    @KafkaListener(topics = "tre.purchase.grn-posted.v1", groupId = "${spring.application.name}.grn")
    public void onGrnPosted(String value) {
        EventEnvelope event = reader.read(value);
        long grnId = event.payload().get("grnId").asLong();
        try {
            tx.executeWithoutResult(s -> {
                if (guard.firstDelivery("inventory.grn", event)) {
                    posting.postGrn(event);
                }
            });
            log.info("event.action=grn.stock-posted grnId={}", grnId);
        } catch (BusinessException e) {
            log.warn("event.action=grn.stock-rejected grnId={} code={} reason={}", grnId, e.getCode(), e.getMessage());
            tx.executeWithoutResult(s -> {
                if (guard.firstDelivery("inventory.grn", event)) {
                    posting.reject(grnId, e.getCode(), e.getMessage());
                }
            });
        }
    }

    @KafkaListener(topics = "tre.purchase.qc-completed.v1", groupId = "${spring.application.name}.qc")
    public void onQcCompleted(String value) {
        EventEnvelope event = reader.read(value);
        tx.executeWithoutResult(s -> {
            if (guard.firstDelivery("inventory.qc", event)) {
                posting.postQc(event);
            }
        });
        log.info("event.action=qc.stock-moved grnId={}", event.payload().path("grnId").asLong());
    }
}
