package com.example.EPustok.payment;

import com.example.EPustok.identity.UserRepository;
import com.example.EPustok.payment.PaymentStore.BuyerOrder;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Charges an order through a PaymentGateway. The amount is always the order total from the database.
 * Idempotency: a replayed key returns the stored result without a second row or a second charge. The
 * order row lock serializes requests for one order, and the UNIQUE constraints in V12 are the backstop.
 */
@Service
@Transactional
public class PaymentService {
    static final int MAX_KEY_LENGTH = 100;

    private final PaymentStore store;
    private final PaymentGatewayFactory gateways;
    private final UserRepository users;
    private final ApplicationEventPublisher events;

    public PaymentService(PaymentStore store, PaymentGatewayFactory gateways, UserRepository users,
                          ApplicationEventPublisher events) {
        this.store = store;
        this.gateways = gateways;
        this.users = users;
        this.events = events;
    }

    @PreAuthorize("hasAnyRole('BUYER','MERCHANT')")
    public PaymentRecord pay(String email, UUID orderId, String gatewayKey, String idempotencyKey, String testCard) {
        PaymentGateway gateway = gateways.select(gatewayKey);
        String key = requireKey(idempotencyKey);
        BuyerOrder order = store.lockBuyerOrder(uid(email), orderId).orElseThrow(PaymentService::notFound);

        // Keys are globally unique. A known key either replays its own order's result or conflicts.
        Optional<PaymentRecord> known = store.findByIdempotencyKey(key);
        if (known.isPresent()) {
            if (!known.get().orderId().equals(orderId)) {
                throw conflict("This idempotency key was already used for another order.");
            }
            return known.get();
        }

        // One payment row per order. Only a FAILED attempt may be retried, and only with a new key.
        Optional<PaymentRecord> existing = store.findByOrder(orderId);
        if (existing.isPresent() && existing.get().status() != PaymentStatus.FAILED) {
            throw conflict("This order already has a " + existing.get().status() + " payment.");
        }
        if (!"PLACED".equals(order.status())) {
            throw conflict("This order can no longer be paid.");
        }

        PaymentResult result = gateway.charge(new PaymentRequest(orderId, order.total(), key, testCard));
        PaymentRecord record = new PaymentRecord(orderId, gateway.name(), order.total(), result.status(), key, 0, null,
                BigDecimal.ZERO, result.transactionId());
        try {
            if (existing.isPresent()) {
                if (!store.replaceFailed(orderId, record)) {
                    throw conflict("This order already has a payment. Reload the order.");
                }
            } else {
                store.insert(record);
            }
        } catch (DataIntegrityViolationException e) {
            throw conflict("This payment was already recorded. Reload the order.");
        }

        store.recordAttempt(orderId, record.gateway());
        if (record.status() == PaymentStatus.COMPLETED) {
            if (!store.markOrderProcessing(orderId)) {
                throw conflict("This order can no longer be paid.");
            }
            events.publishEvent(new PaymentCompletedEvent(orderId));
        }
        return record;
    }

    @Transactional(readOnly = true)
    public Optional<PaymentRecord> payment(String email, UUID orderId) {
        store.findBuyerOrder(uid(email), orderId).orElseThrow(PaymentService::notFound);
        return store.findByOrder(orderId);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('ADMIN')")
    public Optional<PaymentRecord> paymentForAdmin(UUID orderId) {
        return store.findByOrder(orderId);
    }

    /**
     * Admin confirms that a PENDING online payment arrived; the order moves to PROCESSING in the same transaction.
     * attempt is the version of the payment the admin looked at: a newer attempt is refused with 409.
     */
    @PreAuthorize("hasRole('ADMIN')")
    public void confirm(UUID orderId, long attempt) {
        settle(orderId, PaymentStatus.COMPLETED, attempt);
        if (!store.markOrderProcessing(orderId)) {
            throw conflict("This order can no longer be paid.");
        }
        events.publishEvent(new PaymentCompletedEvent(orderId));
    }

    /** Admin marks a PENDING online payment as failed. The order stays PLACED so the buyer can retry. */
    @PreAuthorize("hasRole('ADMIN')")
    public void fail(UUID orderId, long attempt) {
        settle(orderId, PaymentStatus.FAILED, attempt);
    }

    /** The order row lock serializes this with buyer retries, cancellation and unpaid-order expiry. */
    private void settle(UUID orderId, PaymentStatus result, long attempt) {
        BuyerOrder order = store.lockOrder(orderId).orElseThrow(PaymentService::notFound);
        PaymentRecord payment = store.findByOrder(orderId)
                .orElseThrow(() -> conflict("This order has no payment to settle."));
        if ("COD".equals(payment.gateway())) {
            throw conflict("Cash on delivery is completed automatically when the order is delivered.");
        }
        if (payment.status() != PaymentStatus.PENDING || !"PLACED".equals(order.status())) {
            throw conflict("Only a pending payment of an open order can be confirmed or failed.");
        }
        if (payment.version() != attempt || !store.settlePending(orderId, result, attempt)) {
            throw conflict("This payment changed since you opened the order. Check the current attempt and try again.");
        }
    }

    /** One signed outcome of the simulated gateway page, ready to be posted back. */
    public record SimulatedOutcome(GatewayCallback.Outcome outcome, Map<String, String> fields) {}

    /** What the simulated gateway page of a pending payment shows. */
    public record SimulatedCheckout(UUID orderId, String gatewayName, BigDecimal amount, long attempt,
                                    List<SimulatedOutcome> outcomes) {}

    /** The result of an accepted callback. replayed is true when this attempt had already been reported this way. */
    public record CallbackResult(GatewayCallback.Outcome outcome, boolean replayed) {}

    /** Where the buyer continues a pending hosted payment; empty for any other payment. payment may be null. */
    @Transactional(readOnly = true)
    public Optional<String> checkoutPath(PaymentRecord payment) {
        if (payment == null || payment.status() != PaymentStatus.PENDING) {
            return Optional.empty();
        }
        return gateways.enabled(payment.gateway()).flatMap(g -> g.checkoutPath(payment.orderId()));
    }

    /**
     * The simulated gateway page for the buyer's own pending payment. Empty when there is nothing to pay there: no
     * pending payment, a closed order, or a gateway that is not an enabled simulation.
     */
    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('BUYER','MERCHANT')")
    public Optional<SimulatedCheckout> simulatedCheckout(String email, UUID orderId) {
        BuyerOrder order = store.findBuyerOrder(uid(email), orderId).orElseThrow(PaymentService::notFound);
        if (!"PLACED".equals(order.status())) {
            return Optional.empty();
        }
        return store.findByOrder(orderId)
                .filter(p -> p.status() == PaymentStatus.PENDING)
                .flatMap(p -> gateways.simulated(p.gateway()).map(gateway -> new SimulatedCheckout(orderId,
                        gateway.displayName(), p.amount(), p.version(),
                        Arrays.stream(GatewayCallback.Outcome.values())
                                .map(outcome -> new SimulatedOutcome(outcome,
                                        gateway.signedCallback(orderId, p.version(), p.amount(), outcome)))
                                .toList())));
    }

    /**
     * Applies a gateway callback to the buyer's own order. The signature is verified by the gateway; then the order,
     * attempt and amount must match the pending payment, and each attempt is applied once. Repeating the same result
     * changes nothing; a different result for an attempt that was already reported is refused.
     */
    @PreAuthorize("hasAnyRole('BUYER','MERCHANT')")
    public CallbackResult handleCallback(String email, UUID orderId, Map<String, String> fields) {
        BuyerOrder order = store.lockBuyerOrder(uid(email), orderId).orElseThrow(PaymentService::notFound);
        GatewayCallback callback = gateways.enabled(fields.get("gateway"))
                .filter(HostedPaymentGateway.class::isInstance)
                .flatMap(g -> ((HostedPaymentGateway) g).verifyCallback(orderId, fields))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "The payment response is not valid or has expired. Open the payment page again."));

        Optional<GatewayCallback.Outcome> earlier = store.findCallback(orderId, callback.attempt());
        if (earlier.isPresent()) {
            if (earlier.get() != callback.outcome()) {
                throw conflict("This payment attempt already has a different result.");
            }
            return new CallbackResult(callback.outcome(), true);
        }
        PaymentRecord payment = store.findByOrder(orderId)
                .orElseThrow(() -> conflict("This order has no payment to complete."));
        if (!payment.gateway().equals(callback.gateway()) || payment.version() != callback.attempt()
                || payment.status() != PaymentStatus.PENDING || !"PLACED".equals(order.status())) {
            throw conflict("This payment is no longer open. Check the order.");
        }
        if (callback.amount().compareTo(payment.amount()) != 0 || callback.amount().compareTo(order.total()) != 0) {
            throw conflict("The paid amount does not match the order.");
        }
        try {
            store.insertCallback(orderId, callback);
        } catch (DataIntegrityViolationException e) {
            throw conflict("This payment was already recorded. Reload the order.");
        }
        boolean paid = callback.outcome() == GatewayCallback.Outcome.SUCCESS;
        if (!store.settlePending(orderId, paid ? PaymentStatus.COMPLETED : PaymentStatus.FAILED, callback.attempt())) {
            throw conflict("This payment is no longer open. Check the order.");
        }
        if (paid) {
            store.saveTransaction(orderId, callback.transactionId());
            if (!store.markOrderProcessing(orderId)) {
                throw conflict("This order can no longer be paid.");
            }
            events.publishEvent(new PaymentCompletedEvent(orderId));
        }
        return new CallbackResult(callback.outcome(), false);
    }

    /**
     * Records the refund of one seller's shipment and asks the gateway to pay it back. A shipment that is already
     * refunded returns its stored refund: nothing is written and no gateway is called. The caller (the order module)
     * decides which shipments may be refunded and what happens to their goods; this method enforces that the payment
     * completed, that no more than the collected amount goes back, and once per shipment.
     */
    @PreAuthorize("hasRole('ADMIN')")
    public Refund refund(UUID orderId, long sellerId, BigDecimal amount, String reason, long adminId) {
        store.lockOrder(orderId).orElseThrow(PaymentService::notFound);
        Optional<Refund> done = store.findRefund(orderId, sellerId);
        if (done.isPresent()) {
            return done.get();
        }
        PaymentRecord payment = store.findByOrder(orderId)
                .filter(p -> p.status() == PaymentStatus.COMPLETED)
                .orElseThrow(() -> conflict("Only a completed payment can be refunded."));
        if (amount == null || amount.signum() <= 0 || amount.compareTo(payment.refundable()) > 0) {
            throw conflict("The refund is more than the amount still held for this order.");
        }
        RefundRequest request = new RefundRequest(orderId, payment.transactionId(), amount,
                "refund:" + orderId + ":" + sellerId);
        Optional<PaymentGateway> gateway = gateways.enabled(payment.gateway());
        if (gateway.isEmpty() && payment.transactionId() != null) {
            throw conflict("Enable the " + payment.gateway() + " gateway to refund this payment.");
        }
        RefundResult result = gateway.map(g -> g.refund(request)).orElseGet(RefundResult::manual);
        if (result.outcome() == RefundResult.Outcome.REFUSED) {
            throw conflict("The gateway refused the refund. Nothing was changed.");
        }
        Refund refund = new Refund(orderId, sellerId, amount, payment.gateway(),
                result.outcome() == RefundResult.Outcome.ACCEPTED ? Refund.Method.GATEWAY : Refund.Method.MANUAL,
                result.reference(), reason, adminId);
        try {
            store.insertRefund(refund);
        } catch (DataIntegrityViolationException e) {
            throw conflict("This shipment was already refunded. Reload the order.");
        }
        if (!store.addRefunded(orderId, amount)) {
            throw conflict("This payment changed. Reload the order and try again.");
        }
        return refund;
    }

    private long uid(String email) {
        return users.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .getId();
    }

    private static String requireKey(String idempotencyKey) {
        String key = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (key.isEmpty() || key.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("Idempotency key must be 1 to " + MAX_KEY_LENGTH + " characters.");
        }
        return key;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
