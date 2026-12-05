package com.example.EPustok.order;

import com.example.EPustok.identity.UserRepository;
import com.example.EPustok.market.Commission;
import com.example.EPustok.market.CommissionPolicy;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
@PreAuthorize("hasAnyRole('BUYER','MERCHANT')")
public class CheckoutService {
    /** Upper bound for one order. Far below NUMERIC(18,2), so totals cannot overflow. */
    static final BigDecimal MAX_ORDER_TOTAL = new BigDecimal("100000000.00");

    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final CommissionPolicy commissions;
    private final ApplicationEventPublisher events;
    private final int maxOpenUnpaid;
    private final int maxQuantityPerLine;

    /** Default limits. */
    public CheckoutService(JdbcTemplate jdbc, UserRepository users, CommissionPolicy commissions,
                           ApplicationEventPublisher events) {
        this(jdbc, users, commissions, events, 5, 20);
    }

    @Autowired
    public CheckoutService(JdbcTemplate jdbc, UserRepository users, CommissionPolicy commissions,
                           ApplicationEventPublisher events,
                           @Value("${order.max-open-unpaid:5}") int maxOpenUnpaid,
                           @Value("${order.max-quantity-per-line:20}") int maxQuantityPerLine) {
        this.jdbc = jdbc;
        this.users = users;
        this.commissions = commissions;
        this.events = events;
        this.maxOpenUnpaid = maxOpenUnpaid;
        this.maxQuantityPerLine = maxQuantityPerLine;
    }

    /** Result of a checkout. replayed is true when the requestId already produced an order. */
    public record PlaceResult(UUID orderId, boolean replayed) {}

    private long uid(String email) {
        return users.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .getId();
    }

    /** Checkout without a price check. Kept for existing callers. */
    public UUID place(String email, String name, String phone, String address, UUID requestId) {
        return place(email, name, phone, address, requestId, null).orderId();
    }

    /** Checkout for a cash on delivery order. */
    public PlaceResult place(String email, String name, String phone, String address, UUID requestId,
                             BigDecimal expectedTotal) {
        return place(email, name, phone, address, requestId, expectedTotal, "COD");
    }

    /**
     * Places the order from the buyer's cart. expectedTotal is the total the buyer saw on the checkout page;
     * null skips the check. A mismatch is rejected before any stock is reserved or any row is written.
     * A replayed requestId returns the existing order with replayed=true and writes nothing.
     */
    public PlaceResult place(String email, String name, String phone, String address, UUID requestId,
                             BigDecimal expectedTotal, String paymentMethod) {
        long buyer = uid(email);
        // NO KEY UPDATE serializes this buyer's checkouts but still lets other buyers' orders reference the row as a
        // seller. A plain FOR UPDATE deadlocks when two users buy from each other at the same time.
        jdbc.queryForObject("SELECT id FROM identity_users WHERE id=? FOR NO KEY UPDATE", Long.class, buyer);
        var previous = jdbc.query(
                "SELECT id FROM purchase_order WHERE buyer_id=? AND request_id=?",
                (r, n) -> r.getObject(1, UUID.class), buyer, requestId);
        if (!previous.isEmpty()) {
            return new PlaceResult(previous.get(0), true);
        }

        // Books first, then listings, each by id: cancellation locks in the same order. The last column marks a
        // seller who was disabled or is no longer approved.
        var lines = jdbc.query(
                "SELECT b.id,b.seller_id,b.title,b.price,c.quantity,NOT (u.enabled AND p.status='APPROVED') FROM cart_item c JOIN book b ON b.id=c.book_id JOIN identity_users u ON u.id=b.seller_id JOIN seller_profile p ON p.id=b.seller_id WHERE c.user_id=? ORDER BY b.id FOR NO KEY UPDATE OF b,c",
                (r, n) -> new Line(r.getLong(1), r.getLong(2), r.getString(3), r.getBigDecimal(4), r.getInt(5), r.getBoolean(6)),
                buyer);
        var resellLines = jdbc.query(
                "SELECT r.id, r.user_id, r.title, r.price, r.status, NOT u.enabled, k.name FROM resell_cart_item c JOIN marketplace_resell_listings r ON r.id=c.listing_id JOIN identity_users u ON u.id=r.user_id LEFT JOIN category k ON k.id=r.category_id WHERE c.user_id=? ORDER BY r.id FOR NO KEY UPDATE OF r,c",
                (r, n) -> new ResellLine(r.getLong(1), r.getLong(2), r.getString(3), r.getBigDecimal(4), r.getString(5), r.getBoolean(6), r.getString(7)),
                buyer);

        if (lines.isEmpty() && resellLines.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Your cart is empty.");
        }
        // Not counted: a failed delivery (the parcel is on its way back, or a cash order whose payment has failed), and a
        // failed payment that cannot be retried, because PaymentService only retries an order that is still PLACED.
        Integer open = jdbc.queryForObject(
                "SELECT COUNT(*)::integer FROM purchase_order o WHERE o.buyer_id=? AND o.status NOT IN ('DELIVERED','DELIVERY_FAILED','RETURNED','CANCELLED') AND NOT EXISTS (SELECT 1 FROM payment_payments p WHERE p.order_id=o.id AND p.status IN ('COMPLETED','REFUNDED')) AND NOT EXISTS (SELECT 1 FROM payment_payments p WHERE p.order_id=o.id AND p.status='FAILED' AND o.status<>'PLACED')",
                Integer.class, buyer);
        if (open != null && open >= maxOpenUnpaid) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You already have " + open
                    + " unpaid orders. Pay or cancel one, or wait for a delivery, before ordering again.");
        }

        // All validation and the total are computed before any write, so a price mismatch changes nothing.
        BigDecimal total = BigDecimal.ZERO;
        for (var l : lines) {
            if (l.seller() == buyer) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Your cart contains your own book. Remove it before ordering.");
            }
            if (l.blocked()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, l.title() + " is no longer available. Remove it from your cart.");
            }
            if (l.quantity() < 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Stock changed for " + l.title() + ". Update your cart.");
            }
            if (l.quantity() > maxQuantityPerLine) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "You can order up to " + maxQuantityPerLine
                        + " copies of " + l.title() + ". Update your cart.");
            }
            total = total.add(l.price().multiply(BigDecimal.valueOf(l.quantity())));
        }
        for (var r : resellLines) {
            if (r.seller() == buyer) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Your cart contains your own listing. Remove it before ordering.");
            }
            if (r.blocked() || !"AVAILABLE".equals(r.status()) || r.price() == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, r.title() + " is no longer available. Remove it from your cart.");
            }
            total = total.add(r.price());
        }
        if (total.compareTo(MAX_ORDER_TOTAL) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This order is too large. Remove some books and try again.");
        }
        if (expectedTotal != null && total.compareTo(expectedTotal) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Prices changed since you opened checkout. Review your order and try again.");
        }

        // Stock is reserved before any order row is written. The conditional UPDATE is the only stock check:
        // 0 updated rows means another buyer took the stock first, so the 409 rolls the whole transaction back.
        for (var l : lines) {
            int changed = jdbc.update(
                    "UPDATE book SET stock=stock-?,version=version+1 WHERE id=? AND stock>=?",
                    l.quantity(), l.book(), l.quantity());
            if (changed != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Stock changed for " + l.title() + ". Update your cart.");
            }
        }

        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO purchase_order(id,buyer_id,recipient_name,phone,address,total,request_id,payment_method) VALUES (?,?,?,?,?,?,?,?)",
                id, buyer, name.trim(), phone.trim(), address.trim(), total, requestId, paymentMethod);

        for (var l : lines) {
            jdbc.update(
                    "INSERT INTO order_item(order_id,book_id,seller_id,title,unit_price,quantity) VALUES (?,?,?,?,?,?)",
                    id, l.book(), l.seller(), l.title(), l.price(), l.quantity());
        }
        for (var r : resellLines) {
            // Snapshot of the commission at sale time. It comes out of the seller's price; the buyer's total is unchanged.
            Commission commission = commissions.forSale(r.price(), r.category());
            jdbc.update(
                    "INSERT INTO order_item(order_id,book_id,listing_id,seller_id,title,unit_price,quantity,commission_rate,commission_amount) VALUES (?,NULL,?,?,?,?,1,?,?)",
                    id, r.listingId(), r.seller(), r.title(), r.price(), commission.ratePercent(), commission.amount());
            int changed = jdbc.update(
                    "UPDATE marketplace_resell_listings SET status='CLOSED' WHERE id=? AND status='AVAILABLE'",
                    r.listingId());
            if (changed != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, r.title() + " is no longer available.");
            }
        }

        jdbc.update("INSERT INTO seller_shipment(order_id,seller_id) SELECT DISTINCT order_id,seller_id FROM order_item WHERE order_id=?", id);
        jdbc.update("DELETE FROM cart_item WHERE user_id=?", buyer);
        jdbc.update("DELETE FROM resell_cart_item WHERE user_id=?", buyer);
        events.publishEvent(new OrderPlacedEvent(id));
        return new PlaceResult(id, false);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> order(String email, UUID id) {
        var rows = jdbc.queryForList("SELECT * FROM purchase_order WHERE id=? AND buyer_id=?", id, uid(email));
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return rows.get(0);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> items(String email, UUID id) {
        order(email, id);
        return jdbc.queryForList(
                "SELECT i.title,i.unit_price,i.quantity,i.unit_price*i.quantity AS subtotal,s.status AS shipment_status FROM order_item i JOIN seller_shipment s ON s.order_id=i.order_id AND s.seller_id=i.seller_id WHERE i.order_id=? ORDER BY i.id",
                id);
    }

    /** The buyer's own order, one row per seller shipment, with failed delivery, return and refund details. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> shipments(String email, UUID id) {
        order(email, id);
        return ShipmentViews.forBuyer(jdbc, id);
    }

    private record Line(long book, long seller, String title, BigDecimal price, int quantity, boolean blocked) {}
    private record ResellLine(long listingId, long seller, String title, BigDecimal price, String status, boolean blocked,
                              String category) {}
}
