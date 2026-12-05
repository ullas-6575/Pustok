package com.example.EPustok.notification;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Turns an event into the messages to send. It reads committed order and exchange rows; events carry only ids.
 * Messages hold no names, email addresses, phone numbers or delivery addresses.
 */
@Component
public class NotificationComposer {
    private final JdbcTemplate jdbc;

    public NotificationComposer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private record OrderHead(long buyerId, BigDecimal total) {}
    private record Sale(long sellerId, int copies) {}

    public List<NotificationMessage> orderPlaced(UUID orderId) {
        List<NotificationMessage> messages = new ArrayList<>();
        order(orderId).forEach(order -> {
            messages.add(message(order.buyerId(), NotificationType.ORDER_PLACED, orderId, "Order placed",
                    "Your order " + shortId(orderId) + " was placed. Total BDT " + order.total() + "."));
            for (Sale sale : sales(orderId)) {
                messages.add(message(sale.sellerId(), NotificationType.SALE_RECEIVED, orderId, "New sale",
                        "Order " + shortId(orderId) + " includes " + sale.copies()
                                + (sale.copies() == 1 ? " book" : " books") + " from you. See Sales."));
            }
        });
        return messages;
    }

    public List<NotificationMessage> paymentCompleted(UUID orderId) {
        List<NotificationMessage> messages = new ArrayList<>();
        order(orderId).forEach(order -> {
            messages.add(message(order.buyerId(), NotificationType.PAYMENT_COMPLETED, orderId, "Payment completed",
                    "Payment of BDT " + collected(orderId, order.total()) + " for order " + shortId(orderId)
                            + " is complete."));
            for (Sale sale : paidSales(orderId)) {
                messages.add(message(sale.sellerId(), NotificationType.SALE_PAID, orderId, "Sale paid",
                        "Payment for order " + shortId(orderId) + " is complete."));
            }
        });
        return messages;
    }

    /** returned is false for a failed delivery, true once the parcel is back with the seller. */
    public List<NotificationMessage> shipmentProblem(UUID orderId, long sellerId, boolean returned) {
        String reference = orderId + ":" + sellerId;
        String order = shortId(orderId);
        return order(orderId).stream().flatMap(head -> java.util.stream.Stream.of(
                message(head.buyerId(), returned ? NotificationType.SHIPMENT_RETURNED : NotificationType.DELIVERY_FAILED,
                        reference, returned ? "Parcel returned" : "Delivery failed",
                        returned ? "A parcel of order " + order + " was not delivered and is back with its seller."
                                : "A parcel of order " + order + " could not be delivered."),
                message(sellerId, returned ? NotificationType.SALE_RETURNED : NotificationType.SALE_DELIVERY_FAILED,
                        reference, returned ? "Sale returned" : "Delivery failed",
                        returned ? "Your parcel of order " + order + " was returned. Its books are back in stock."
                                : "Your parcel of order " + order + " could not be delivered. See Sales.")))
                .toList();
    }

    public List<NotificationMessage> refundIssued(UUID orderId, long sellerId) {
        String reference = orderId + ":" + sellerId;
        String order = shortId(orderId);
        return jdbc.query(
                "SELECT o.buyer_id,r.amount,r.method FROM payment_refunds r JOIN purchase_order o ON o.id=r.order_id WHERE r.order_id=? AND r.seller_id=?",
                (r, n) -> List.of(
                        message(r.getLong(1), NotificationType.REFUND_ISSUED, reference, "Refund recorded",
                                "A refund of BDT " + r.getBigDecimal(2) + " for order " + order + " was recorded. "
                                        + ("MANUAL".equals(r.getString(3)) ? "It is returned to you outside Pustok."
                                                : "It went through the simulated gateway.")),
                        message(sellerId, NotificationType.SALE_REFUNDED, reference, "Sale refunded",
                                "Your part of order " + order + " (BDT " + r.getBigDecimal(2)
                                        + ") was refunded to the buyer. No commission is due on it.")),
                orderId, sellerId).stream().flatMap(List::stream).toList();
    }

    public List<NotificationMessage> exchangeAccepted(long offerId) {
        return jdbc.query(
                "SELECT o.offerer_id,o.offered_title,l.title FROM marketplace_exchange_offers o JOIN marketplace_resell_listings l ON l.id=o.listing_id WHERE o.id=? AND o.status='ACCEPTED'",
                (r, n) -> NotificationMessage.builder()
                        .recipientId(r.getLong(1))
                        .type(NotificationType.EXCHANGE_ACCEPTED)
                        .reference(Long.toString(offerId))
                        .title("Exchange offer accepted")
                        .body("Your offer of \"" + r.getString(2) + "\" for \"" + r.getString(3)
                                + "\" was accepted. Open Resell & Exchange to chat with the owner.")
                        .build(),
                offerId);
    }

    private List<OrderHead> order(UUID orderId) {
        return jdbc.query("SELECT buyer_id,total FROM purchase_order WHERE id=?",
                (r, n) -> new OrderHead(r.getLong(1), r.getBigDecimal(2)), orderId);
    }

    private List<Sale> sales(UUID orderId) {
        return jdbc.query(
                "SELECT seller_id,SUM(quantity)::integer FROM order_item WHERE order_id=? GROUP BY seller_id ORDER BY seller_id",
                (r, n) -> new Sale(r.getLong(1), r.getInt(2)), orderId);
    }

    /** What was collected: less than the total when cash on delivery covered only part of the order. */
    private BigDecimal collected(UUID orderId, BigDecimal total) {
        return jdbc.query("SELECT collected_amount FROM payment_payments WHERE order_id=?",
                        (r, n) -> r.getBigDecimal(1), orderId)
                .stream().filter(java.util.Objects::nonNull).findFirst().orElse(total);
    }

    /** The sellers whose books the payment is for: not those cancelled, undelivered or returned. */
    private List<Sale> paidSales(UUID orderId) {
        return jdbc.query(
                "SELECT i.seller_id,SUM(i.quantity)::integer FROM order_item i JOIN seller_shipment s ON s.order_id=i.order_id AND s.seller_id=i.seller_id "
                        + "WHERE i.order_id=? AND s.status NOT IN ('CANCELLED','DELIVERY_FAILED','RETURNED') GROUP BY i.seller_id ORDER BY i.seller_id",
                (r, n) -> new Sale(r.getLong(1), r.getInt(2)), orderId);
    }

    private static NotificationMessage message(long recipient, NotificationType type, UUID orderId, String title, String body) {
        return message(recipient, type, orderId.toString(), title, body);
    }

    private static NotificationMessage message(long recipient, NotificationType type, String reference, String title,
                                               String body) {
        return NotificationMessage.builder()
                .recipientId(recipient)
                .type(type)
                .reference(reference)
                .title(title)
                .body(body)
                .build();
    }

    private static String shortId(UUID orderId) {
        return orderId.toString().substring(0, 8);
    }
}
