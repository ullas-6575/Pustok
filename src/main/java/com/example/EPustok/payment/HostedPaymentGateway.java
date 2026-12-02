package com.example.EPustok.payment;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * A payment method on which the buyer authorises the payment on the gateway's own page, which then reports the result
 * back through the buyer's browser. This is the contract a real bKash or Nagad adapter would implement. None exists
 * here: that needs merchant credentials. BkashGateway and NagadGateway are local simulations (SimulatedGateway).
 *
 * <p>A real adapter has to provide:
 * <ol>
 * <li>{@code charge}: create the payment at the provider for exactly {@code request.amount()}, using
 * {@code request.idempotencyKey()} as the merchant invoice id, and answer PENDING. It is called inside a database
 * transaction that holds the order lock, so it needs a short timeout, or the call has to move outside the
 * transaction.</li>
 * <li>{@code checkoutPath}: the address of the provider's payment page for the order's pending payment (the adapter
 * keeps the provider's payment id from {@code charge} to build it). Checkout reaches it by redirecting a form post, so
 * the provider's origin has to be allowed by the Content-Security-Policy ({@code form-action}).</li>
 * <li>{@code verifyCallback}: accept a callback only if the provider's signature is valid (or after confirming the
 * result with the provider's query API), it is fresh, and it names this order, attempt and amount. PaymentService
 * checks those against the stored payment and applies each attempt at most once.</li>
 * <li>{@code refund}: call the provider's refund API for {@code request.transactionId()} and pay out at most once per
 * {@code request.idempotencyKey()}, because a transaction that fails after the call is retried with the same key.
 * Answer REFUSED when unsure.</li>
 * </ol>
 *
 * <p>Not covered, and needed before real money: a return route for the provider (the only callback route takes a
 * same-origin POST from the signed-in buyer with a CSRF token, which a cross-site provider redirect cannot send);
 * a server-to-server notification route, which would have to be anonymous and verified by signature alone;
 * reconciliation of payments whose callback never arrives, including a success reported after the order was cancelled
 * or expired, which must be refunded; recording a refund before calling the provider; and secret storage and rotation.
 */
public interface HostedPaymentGateway extends PaymentGateway {
    /**
     * Checks a callback for this order. Empty when it is forged, altered, incomplete, expired or meant for another
     * gateway. The result still has to be matched against the stored payment.
     */
    Optional<GatewayCallback> verifyCallback(UUID orderId, Map<String, String> fields);
}
