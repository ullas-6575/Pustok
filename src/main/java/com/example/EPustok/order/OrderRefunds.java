package com.example.EPustok.order;

import com.example.EPustok.identity.UserRepository;
import com.example.EPustok.payment.PaymentRecord;
import com.example.EPustok.payment.PaymentService;
import com.example.EPustok.payment.PaymentStatus;
import com.example.EPustok.payment.Refund;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Admin refunds of a completed payment. Money is given back per seller shipment, each at most once, by
 * PaymentService; this class applies what the refund means for the goods (OrderState.refundRule): a shipment that
 * never left is cancelled, which returns its stock and reopens its used-book listings; a shipment that left keeps its
 * stock as it is until it is RETURNED. The commission of a refunded shipment is reversed.
 *
 * <p>Everything runs in one transaction under the order row lock, so refunds, shipment updates and cancellations of
 * one order are serialized. Repeating a refund that already happened changes nothing and calls no gateway.
 */
@Service
@Transactional
@PreAuthorize("hasRole('ADMIN')")
public class OrderRefunds {
    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final PaymentService payments;
    private final ApplicationEventPublisher events;

    public OrderRefunds(JdbcTemplate jdbc, UserRepository users, PaymentService payments,
                        ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.users = users;
        this.payments = payments;
        this.events = events;
    }

    /**
     * What a call did. shipments is 0 when everything asked for had been refunded before. manual is true when at least
     * part of the money has to be returned outside the application.
     */
    public record Summary(int shipments, BigDecimal amount, boolean manual) {
        static final Summary NOTHING = new Summary(0, BigDecimal.ZERO, false);
    }

    private record Shipment(long seller, OrderState state, BigDecimal amount, boolean refunded) {}

    /**
     * Cancels a paid order of which nothing has shipped and refunds every shipment not refunded yet. Refused when any
     * of those has shipped: refund shipments one by one then.
     */
    public Summary cancelAndRefund(String adminEmail, UUID orderId, String reason) {
        String why = requireReason(reason);
        long admin = uid(adminEmail);
        ShipmentService.lockOrder(jdbc, orderId);
        List<Shipment> shipments = shipments(orderId);
        List<Shipment> open = shipments.stream().filter(s -> !s.refunded()).toList();
        if (!shipments.isEmpty() && open.isEmpty()) {
            return Summary.NOTHING;
        }
        PaymentRecord payment = requireCompletedPayment(orderId);
        if ("COD".equals(payment.gateway())
                || open.stream().anyMatch(s -> s.state().refundRule() != OrderState.RefundRule.CANCELS_SHIPMENT
                        && s.state() != OrderState.CANCELLED)) {
            throw conflict("Part of this order has already shipped. Refund the shipments one by one.");
        }
        return refund(orderId, open, why, admin);
    }

    /**
     * Refunds one seller's shipment. seen is the shipment status shown to the admin: if it has changed, nothing
     * happens, because the refund could then mean something else for the stock.
     */
    public Summary refundShipment(String adminEmail, UUID orderId, long sellerId, OrderState seen, String reason) {
        String why = requireReason(reason);
        long admin = uid(adminEmail);
        ShipmentService.lockOrder(jdbc, orderId);
        Shipment shipment = shipments(orderId).stream().filter(s -> s.seller() == sellerId).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Shipment not found."));
        if (shipment.refunded()) {
            return Summary.NOTHING;
        }
        if (shipment.state() != seen) {
            throw conflict("This shipment changed since you opened the order. Check its status and try again.");
        }
        PaymentRecord payment = requireCompletedPayment(orderId);
        if (shipment.state().refundRule() == OrderState.RefundRule.NOT_REFUNDABLE) {
            throw conflict("This shipment is on its way. Record the delivery or the failed delivery before refunding it.");
        }
        if ("COD".equals(payment.gateway()) && !shipment.state().cashCollected()) {
            throw conflict("No cash was collected for this shipment, so there is nothing to refund.");
        }
        return refund(orderId, List.of(shipment), why, admin);
    }

    /** The caller holds the order lock and has checked every shipment. */
    private Summary refund(UUID orderId, List<Shipment> shipments, String reason, long admin) {
        boolean cancels = shipments.stream()
                .anyMatch(s -> s.state().refundRule() == OrderState.RefundRule.CANCELS_SHIPMENT);
        if (cancels) {
            OrderCancellation.lockStock(jdbc, orderId);
        }
        List<Refund> done = new ArrayList<>();
        for (Shipment shipment : shipments) {
            if (shipment.state().refundRule() == OrderState.RefundRule.CANCELS_SHIPMENT
                    && !OrderCancellation.cancelShipment(jdbc, orderId, shipment.seller(), shipment.state())) {
                throw conflict("This shipment changed. Check its status and try again.");
            }
            OrderCancellation.reverseCommission(jdbc, orderId, shipment.seller());
            done.add(payments.refund(orderId, shipment.seller(), shipment.amount(), reason, admin));
            events.publishEvent(new RefundIssuedEvent(orderId, shipment.seller()));
        }
        // A completed payment leaves nothing for recompute to settle, so there is no payment event to publish.
        ShipmentService.recompute(jdbc, orderId);
        return new Summary(done.size(), done.stream().map(Refund::amount).reduce(BigDecimal.ZERO, BigDecimal::add),
                done.stream().anyMatch(Refund::manual));
    }

    private List<Shipment> shipments(UUID orderId) {
        return jdbc.query("SELECT s.seller_id,s.status,"
                        + "(SELECT SUM(i.unit_price*i.quantity) FROM order_item i WHERE i.order_id=s.order_id AND i.seller_id=s.seller_id),"
                        + "EXISTS(SELECT 1 FROM payment_refunds r WHERE r.order_id=s.order_id AND r.seller_id=s.seller_id) "
                        + "FROM seller_shipment s WHERE s.order_id=? ORDER BY s.seller_id",
                (r, n) -> new Shipment(r.getLong(1), OrderState.valueOf(r.getString(2)), r.getBigDecimal(3),
                        r.getBoolean(4)),
                orderId);
    }

    private PaymentRecord requireCompletedPayment(UUID orderId) {
        return payments.paymentForAdmin(orderId)
                .filter(p -> p.status() == PaymentStatus.COMPLETED)
                .orElseThrow(() -> conflict("Only a completed payment can be refunded."));
    }

    private long uid(String email) {
        return users.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .getId();
    }

    private static String requireReason(String reason) {
        String why = ShipmentService.note(reason);
        if (why == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter the reason for the refund.");
        }
        return why;
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
