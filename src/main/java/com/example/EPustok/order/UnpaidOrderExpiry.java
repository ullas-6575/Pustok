package com.example.EPustok.order;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Cancels online-gateway orders that stay unpaid longer than order.unpaid-expiry, which returns their stock and
 * reopens their used-book listings. Cash on delivery orders never expire. A zero or negative value turns it off.
 * The time is counted from purchase_order.payment_window_started_at: the latest payment attempt, or the order's
 * creation, and for orders older than V20 not before that migration ran.
 */
@Component
@EnableScheduling
public class UnpaidOrderExpiry {
    private static final Logger log = LoggerFactory.getLogger(UnpaidOrderExpiry.class);
    private static final int BATCH = 200;
    /** The effective gateway is the payment's, or the method chosen at checkout when no payment was recorded. */
    private static final String OVERDUE =
            "SELECT o.id FROM purchase_order o LEFT JOIN payment_payments p ON p.order_id=o.id "
            + "WHERE o.status='PLACED' AND COALESCE(p.gateway,o.payment_method)<>'COD' "
            + "AND p.status IS DISTINCT FROM 'COMPLETED' AND p.status IS DISTINCT FROM 'REFUNDED' "
            + "AND o.payment_window_started_at < now() - (? * INTERVAL '1 second')";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Duration expiry;

    public UnpaidOrderExpiry(JdbcTemplate jdbc, PlatformTransactionManager transactions,
                             @Value("${order.unpaid-expiry:PT24H}") Duration expiry) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.expiry = expiry;
    }

    @Scheduled(fixedDelayString = "${order.expiry-check-interval:PT5M}", initialDelayString = "${order.expiry-check-interval:PT5M}")
    public void run() {
        int cancelled = expireOverdue();
        if (cancelled > 0) {
            log.info("Cancelled {} unpaid online order(s) older than {}", cancelled, expiry);
        }
    }

    /** Returns the number of orders cancelled. Each order has its own transaction, so one failure skips only that one. */
    int expireOverdue() {
        if (expiry.isZero() || expiry.isNegative()) {
            return 0;
        }
        long seconds = expiry.toSeconds();
        List<UUID> ids = jdbc.query(OVERDUE + " ORDER BY o.payment_window_started_at LIMIT " + BATCH,
                (r, n) -> r.getObject(1, UUID.class), seconds);
        int cancelled = 0;
        for (UUID id : ids) {
            try {
                if (Boolean.TRUE.equals(transaction.execute(status -> expire(id, seconds)))) {
                    cancelled++;
                }
            } catch (RuntimeException e) {
                log.warn("Could not expire unpaid order {}", id, e);
            }
        }
        return cancelled;
    }

    /** Re-checks under the order row lock, so a payment confirmed meanwhile is never cancelled. */
    private boolean expire(UUID id, long seconds) {
        ShipmentService.lockOrder(jdbc, id);
        if (jdbc.query(OVERDUE + " AND o.id=?", (r, n) -> r.getObject(1, UUID.class), seconds, id).isEmpty()
                || !OrderCancellation.shipmentStates(jdbc, id).stream().allMatch(OrderState::buyerMayCancel)) {
            return false;
        }
        OrderCancellation.apply(jdbc, id);
        return true;
    }
}
