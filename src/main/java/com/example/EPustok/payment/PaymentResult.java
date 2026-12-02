package com.example.EPustok.payment;

/** The result of a charge. transactionId is the gateway's own reference for a completed charge, or null. */
public record PaymentResult(PaymentStatus status, String transactionId) {
    public PaymentResult(PaymentStatus status) {
        this(status, null);
    }
}
