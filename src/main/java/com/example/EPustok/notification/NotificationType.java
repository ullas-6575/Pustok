package com.example.EPustok.notification;

/** The kind of event a notification reports. The name is stored in notification_notifications.type (V18). */
public enum NotificationType {
    /** To the buyer: the order was placed. */
    ORDER_PLACED,
    /** To each seller in a new order. */
    SALE_RECEIVED,
    /** To the buyer: the payment completed. */
    PAYMENT_COMPLETED,
    /** To each seller: the order they are part of was paid. */
    SALE_PAID,
    /** To the offerer: the exchange offer was accepted. */
    EXCHANGE_ACCEPTED,
    /** To the buyer: a parcel of the order could not be delivered. */
    DELIVERY_FAILED,
    /** To the seller of that parcel. */
    SALE_DELIVERY_FAILED,
    /** To the buyer: an undelivered parcel is back with its seller. */
    SHIPMENT_RETURNED,
    /** To the seller of that parcel. */
    SALE_RETURNED,
    /** To the buyer: a refund was recorded. */
    REFUND_ISSUED,
    /** To the seller whose shipment was refunded. */
    SALE_REFUNDED;

    /**
     * The page that shows what the notification is about. reference is the offer id, or the order id, followed by ":"
     * and the seller id for events of one shipment.
     */
    public String link(String reference) {
        return switch (this) {
            case ORDER_PLACED, PAYMENT_COMPLETED, DELIVERY_FAILED, SHIPMENT_RETURNED, REFUND_ISSUED ->
                    "/buyer/orders/" + reference.split(":", 2)[0];
            case SALE_RECEIVED, SALE_PAID, SALE_DELIVERY_FAILED, SALE_RETURNED, SALE_REFUNDED -> "/seller/orders";
            case EXCHANGE_ACCEPTED -> "/resell";
        };
    }
}
