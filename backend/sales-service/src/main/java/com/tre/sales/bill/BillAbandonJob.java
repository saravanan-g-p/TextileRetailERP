package com.tre.sales.bill;

import com.tre.sales.config.SalesProperties;
import java.time.LocalDateTime;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Abandons draft bills idle for {@code tre.sales.abandon-after}, one transaction per bill, and publishes
 * bill-abandoned so inventory releases their reservations at once instead of waiting for the reservation TTL.
 * Safe with several instances: each bill is re-checked under its row lock.
 */
@Component
class BillAbandonJob {

    private static final Logger log = LoggerFactory.getLogger(BillAbandonJob.class);

    private final JdbcClient jdbc;
    private final BillService bills;
    private final SalesProperties properties;
    private final TransactionTemplate tx;

    BillAbandonJob(JdbcClient jdbc, BillService bills, SalesProperties properties, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.bills = bills;
        this.properties = properties;
        this.tx = new TransactionTemplate(txManager);
    }

    @Scheduled(fixedDelayString = "${tre.sales.abandon-interval:PT5M}", initialDelayString = "PT1M")
    void run() {
        LocalDateTime cutoff = bills.now().minus(properties.abandonAfter());
        List<String> due = jdbc.sql("SELECT bill_uuid FROM bill WHERE status='DRAFT' AND last_activity_at < ? ORDER BY id LIMIT 500")
                .param(cutoff).query(String.class).list();
        int done = 0;
        for (String uuid : due) {
            try {
                Boolean changed = tx.execute(s -> bills.abandonLocked(uuid, "TIMEOUT"));
                if (Boolean.TRUE.equals(changed)) {
                    done++;
                }
            } catch (RuntimeException e) {
                log.warn("event.action=bill.abandon-failed billUuid={} error={}", uuid, e.toString());
            }
        }
        if (done > 0) {
            log.info("event.action=bill.abandoned-idle count={}", done);
        }
    }
}
