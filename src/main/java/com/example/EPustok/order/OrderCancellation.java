package com.example.EPustok.order;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The stock side of cancellations and returns, shared by buyer cancel, admin cancel, unpaid-order expiry, refunds and
 * returned parcels. The caller runs a transaction and holds the order row lock.
 *
 * <p>Goods are put back only right after a guarded status update moved a shipment into a state that returns stock
 * (CANCELLED or RETURNED). Both states are final, so a shipment's goods are put back at most once.
 */
final class OrderCancellation {
    private OrderCancellation() {}

    static List<OrderState> shipmentStates(JdbcTemplate jdbc, UUID id) {
        return jdbc.queryForList("SELECT status FROM seller_shipment WHERE order_id=?", String.class, id)
                .stream().map(OrderState::valueOf).toList();
    }

    /** A payment that completed, whether or not it was refunded afterwards. */
    static boolean paymentCompleted(JdbcTemplate jdbc, UUID id) {
        Integer completed = jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_payments WHERE order_id=? AND status IN ('COMPLETED','REFUNDED')",
                Integer.class, id);
        return completed != null && completed > 0;
    }

    /**
     * Locks the order's books, then its used-book listings, each by id: the order checkout uses, so the two cannot
     * deadlock. Call it before any shipment of the order is moved to a state that returns stock.
     */
    static void lockStock(JdbcTemplate jdbc, UUID id) {
        jdbc.queryForList("SELECT id FROM book WHERE id IN (SELECT book_id FROM order_item WHERE order_id=?) ORDER BY id FOR NO KEY UPDATE", id);
        jdbc.queryForList("SELECT id FROM marketplace_resell_listings WHERE id IN (SELECT listing_id FROM order_item WHERE order_id=?) ORDER BY id FOR NO KEY UPDATE", id);
    }

    /** Cancels one shipment that has not left the seller. Returns false, changing nothing, if it left that state. */
    static boolean cancelShipment(JdbcTemplate jdbc, UUID id, long seller, OrderState from) {
        if (!from.canTransitionTo(OrderState.CANCELLED) || jdbc.update(
                "UPDATE seller_shipment SET status='CANCELLED' WHERE order_id=? AND seller_id=? AND status=?",
                id, seller, from.name()) != 1) {
            return false;
        }
        returnGoods(jdbc, id, seller);
        return true;
    }

    /**
     * Restores the stock of one seller's lines, reopens their used-book listings and marks their commission as not
     * due. The book version moves on, so a seller's stale edit form cannot overwrite the restored stock. A listing is
     * reopened only while it is still closed and no other live sale holds it.
     */
    static void returnGoods(JdbcTemplate jdbc, UUID id, long seller) {
        jdbc.update("UPDATE book b SET stock=LEAST(b.stock::bigint+i.quantity,2147483647),version=b.version+1 "
                + "FROM (SELECT book_id,SUM(quantity) AS quantity FROM order_item WHERE order_id=? AND seller_id=? "
                + "AND book_id IS NOT NULL GROUP BY book_id) i WHERE i.book_id=b.id", id, seller);
        jdbc.update("UPDATE marketplace_resell_listings r SET status='AVAILABLE' FROM order_item i "
                + "WHERE i.order_id=? AND i.seller_id=? AND i.listing_id=r.id AND r.status='CLOSED' "
                + "AND NOT EXISTS (SELECT 1 FROM order_item o JOIN seller_shipment s ON s.order_id=o.order_id "
                + "AND s.seller_id=o.seller_id WHERE o.listing_id=r.id AND o.order_id<>i.order_id "
                + "AND s.status NOT IN ('CANCELLED','RETURNED'))", id, seller);
        reverseCommission(jdbc, id, seller);
    }

    /** The snapshot taken at checkout stays on the line; only the moment it stopped being due is added, once. */
    static void reverseCommission(JdbcTemplate jdbc, UUID id, long seller) {
        jdbc.update("UPDATE order_item SET commission_reversed_at=CURRENT_TIMESTAMP WHERE order_id=? AND seller_id=? "
                + "AND commission_amount IS NOT NULL AND commission_reversed_at IS NULL", id, seller);
    }

    /**
     * Cancels a whole unpaid order: every shipment that has not left returns its goods, then the order is cancelled
     * and a pending payment is marked failed. The caller has checked that cancellation is allowed.
     */
    static void apply(JdbcTemplate jdbc, UUID id) {
        lockStock(jdbc, id);
        var shipments = jdbc.queryForList("SELECT seller_id,status FROM seller_shipment WHERE order_id=? ORDER BY seller_id", id);
        for (var shipment : shipments) {
            cancelShipment(jdbc, id, ((Number) shipment.get("seller_id")).longValue(),
                    OrderState.valueOf(String.valueOf(shipment.get("status"))));
        }
        jdbc.update("UPDATE purchase_order SET status='CANCELLED' WHERE id=?", id);
        jdbc.update("UPDATE payment_payments SET status='FAILED',version=version+1 WHERE order_id=? AND status='PENDING'", id);
    }
}
