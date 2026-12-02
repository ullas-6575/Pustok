package com.example.EPustok.payment;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One row of payment_payments. version rises with every change of the row, so it identifies the attempt seen.
 *
 * @param collectedAmount what was collected when that is less than amount (cash on delivery with an undelivered
 *                        shipment), otherwise null
 * @param refundedAmount  the sum of the refunds recorded for this payment
 * @param transactionId   the gateway's reference of a completed charge, or null when the gateway gave none
 */
public record PaymentRecord(UUID orderId, String gateway, BigDecimal amount, PaymentStatus status, String idempotencyKey,
                            long version, BigDecimal collectedAmount, BigDecimal refundedAmount, String transactionId) {
    public PaymentRecord(UUID orderId, String gateway, BigDecimal amount, PaymentStatus status, String idempotencyKey,
                         long version) {
        this(orderId, gateway, amount, status, idempotencyKey, version, null, BigDecimal.ZERO, null);
    }

    /** A new attempt that is not stored yet. */
    public PaymentRecord(UUID orderId, String gateway, BigDecimal amount, PaymentStatus status, String idempotencyKey) {
        this(orderId, gateway, amount, status, idempotencyKey, 0);
    }

    /** What the buyer actually paid. Only meaningful for a COMPLETED or REFUNDED payment. */
    public BigDecimal collected() {
        return collectedAmount == null ? amount : collectedAmount;
    }

    public boolean collectedPartly() {
        return collected().compareTo(amount) < 0;
    }

    /** What may still be refunded. */
    public BigDecimal refundable() {
        return status == PaymentStatus.COMPLETED ? collected().subtract(refundedAmount) : BigDecimal.ZERO;
    }
}
