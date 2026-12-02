package com.example.EPustok.payment;

import java.util.Optional;
import java.util.UUID;

/**
 * Strategy: one implementation per payment method. No implementation in this repository performs network I/O or moves
 * real money. A gateway that sends the buyer to its own page implements HostedPaymentGateway.
 */
public interface PaymentGateway {
    /** Gateway key as stored in payment_payments.gateway and sent by the form, e.g. COD or MOCK. */
    String name();

    PaymentResult charge(PaymentRequest request);

    /**
     * Gives money of a completed charge back. The default is a manual refund: nothing is called, and a person returns
     * the money. It runs inside the transaction that records the refund.
     */
    default RefundResult refund(RefundRequest request) {
        return RefundResult.manual();
    }

    /** Where the buyer must go to finish a PENDING charge of this order; empty when there is no such page. */
    default Optional<String> checkoutPath(UUID orderId) {
        return Optional.empty();
    }
}
