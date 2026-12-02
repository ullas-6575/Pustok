package com.example.EPustok.payment;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One row of payment_refunds: the money of one seller's shipment given back. requestedBy and reason are the audit
 * trail; the time is set by the database.
 *
 * @param method           GATEWAY when the gateway accepted a refund call, MANUAL when the money has to be returned
 *                         outside the application
 * @param gatewayReference the gateway's reference of the refund, or null for a manual one
 */
public record Refund(UUID orderId, long sellerId, BigDecimal amount, String gateway, Method method,
                     String gatewayReference, String reason, long requestedBy) {
    public enum Method { GATEWAY, MANUAL }

    public boolean manual() {
        return method == Method.MANUAL;
    }
}
