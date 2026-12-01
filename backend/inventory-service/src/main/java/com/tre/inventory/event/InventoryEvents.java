package com.tre.inventory.event;

import com.tre.commons.outbox.OutboxWriter;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Events inventory publishes (architecture 03, section 4). Payloads are built by the posting code. */
@Component
public class InventoryEvents {

    public static final String STOCK_RECEIVED = "inventory.stock-received";
    public static final String STOCK_RECEIPT_REJECTED = "inventory.stock-receipt-rejected";
    public static final String STOCK_ISSUED = "inventory.stock-issued";
    public static final String SALE_ISSUE_FAILED = "inventory.sale-issue-failed";
    public static final String TRANSFER_DISPATCHED = "inventory.transfer-dispatched";
    public static final String TRANSFER_RECEIVED = "inventory.transfer-received";
    public static final String STOCK_ADJUSTED = "inventory.stock-adjusted";
    public static final String[] ALL = {STOCK_RECEIVED, STOCK_RECEIPT_REJECTED, STOCK_ISSUED, SALE_ISSUE_FAILED, TRANSFER_DISPATCHED,
            TRANSFER_RECEIVED, STOCK_ADJUSTED};

    private final OutboxWriter outbox;

    InventoryEvents(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(String eventType, String aggregateType, Object aggregateId, Map<String, Object> payload) {
        String id = String.valueOf(aggregateId);
        outbox.publish(eventType, 1, aggregateType, id, id, payload);
    }
}
