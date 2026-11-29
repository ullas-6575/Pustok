package com.example.EPustok.payment;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence seam for PaymentService. JdbcPaymentStore is the only implementation at runtime; unit tests
 * use an in-memory fake, so PaymentService can be tested without a database.
 */
public interface PaymentStore {

    record BuyerOrder(UUID id, BigDecimal total, String status) {}

    Optional<BuyerOrder> findBuyerOrder(long buyerId, UUID orderId);

    /** Same as findBuyerOrder, but takes a row lock that serializes payments for this order. */
    Optional<BuyerOrder> lockBuyerOrder(long buyerId, UUID orderId);

    /** Locks the order row, whoever placed it. Used by admin actions. */
    Optional<BuyerOrder> lockOrder(UUID orderId);

    Optional<PaymentRecord> findByIdempotencyKey(String idempotencyKey);

    Optional<PaymentRecord> findByOrder(UUID orderId);

    /** Throws DataIntegrityViolationException when order_id or idempotency_key already exists. */
    void insert(PaymentRecord payment);

    /** Replaces the order's FAILED row with a new attempt. Returns false when the row is no longer FAILED. */
    boolean replaceFailed(UUID orderId, PaymentRecord payment);

    /** Guarded update: moves the order PLACED to PROCESSING only once. Returns false if it was not PLACED. */
    boolean markOrderProcessing(UUID orderId);

    /**
     * Guarded update: moves the order's PENDING payment to {@code result}. Returns false if it was not PENDING or is
     * no longer the attempt with this version.
     */
    boolean settlePending(UUID orderId, PaymentStatus result, long version);

    /** Records the latest attempt on the order itself: its gateway, and a new start of the unpaid-expiry window. */
    void recordAttempt(UUID orderId, String gateway);

    /** Stores the gateway's reference of the order's completed payment. */
    void saveTransaction(UUID orderId, String transactionId);

    /** The outcome already accepted for this attempt of the order's payment. */
    Optional<GatewayCallback.Outcome> findCallback(UUID orderId, long attempt);

    /** Throws DataIntegrityViolationException when a callback for this attempt is already recorded. */
    void insertCallback(UUID orderId, GatewayCallback callback);

    Optional<Refund> findRefund(UUID orderId, long sellerId);

    /** Throws DataIntegrityViolationException when this seller's shipment is already refunded. */
    void insertRefund(Refund refund);

    /**
     * Guarded update: adds to the refunded amount of the order's COMPLETED payment, which becomes REFUNDED once
     * everything collected is back. Returns false, changing nothing, if that would exceed the amount collected.
     */
    boolean addRefunded(UUID orderId, BigDecimal amount);
}
