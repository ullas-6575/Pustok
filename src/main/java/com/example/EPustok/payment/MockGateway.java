package com.example.EPustok.payment;

/**
 * Test gateway. Deterministic and offline: it completes every charge unless the request carries the
 * decline marker, in which case the charge fails. It accepts every refund of a charge it completed.
 */
public class MockGateway implements PaymentGateway {
    public static final String DECLINE_MARKER = "DECLINE";
    private static final String TRANSACTION_PREFIX = "MOCK-";

    @Override
    public String name() {
        return "MOCK";
    }

    @Override
    public PaymentResult charge(PaymentRequest request) {
        if (DECLINE_MARKER.equals(request.testCard())) {
            return new PaymentResult(PaymentStatus.FAILED);
        }
        return new PaymentResult(PaymentStatus.COMPLETED, TRANSACTION_PREFIX + request.orderId());
    }

    @Override
    public RefundResult refund(RefundRequest request) {
        if (request.transactionId() == null) {
            return RefundResult.manual();
        }
        return RefundResult.accepted(TRANSACTION_PREFIX + "RF-" + request.idempotencyKey());
    }
}
