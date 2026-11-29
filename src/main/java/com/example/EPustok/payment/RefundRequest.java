package com.example.EPustok.payment;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What a gateway receives for a refund.
 *
 * @param transactionId  the reference of the completed charge, or null when the gateway never issued one
 * @param idempotencyKey the same for every retry of one refund; a gateway must pay out at most once per key
 */
public record RefundRequest(UUID orderId, String transactionId, BigDecimal amount, String idempotencyKey) {}
