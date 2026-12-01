package com.tre.inventory.reservation;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Releases reservations whose expiry has passed (BR-INV-03 backstop for abandoned bills and lost release calls).
 * One short transaction per reservation so a slow row never holds locks for the whole batch. Safe with two
 * instances: each row is re-checked under its lock and ending it twice is a no-op.
 */
@Component
class ReservationExpiry {

    private static final Logger log = LoggerFactory.getLogger(ReservationExpiry.class);
    private static final int BATCH = 200;
    private final ReservationService reservations;
    private final TransactionTemplate tx;

    ReservationExpiry(ReservationService reservations, PlatformTransactionManager txm) {
        this.reservations = reservations;
        this.tx = new TransactionTemplate(txm);
    }

    @Scheduled(fixedDelayString = "${tre.inventory.expiry-interval:PT1M}", initialDelayString = "PT30S")
    void run() {
        List<Long> due = reservations.dueForExpiry(BATCH);
        int expired = 0;
        for (Long id : due) {
            try {
                Boolean done = tx.execute(s -> reservations.find(id)
                        .map(r -> reservations.endReservation(r, "EXPIRED", "TTL")).orElse(false));
                if (Boolean.TRUE.equals(done)) {
                    expired++;
                }
            } catch (DataAccessException e) {
                log.warn("event.action=reservation.expiry-failed reservationId={} error={}", id, e.getMessage());
            }
        }
        if (expired > 0) {
            log.info("event.action=reservation.expired count={}", expired);
        }
    }
}
