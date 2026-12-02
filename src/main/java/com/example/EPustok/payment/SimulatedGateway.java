package com.example.EPustok.payment;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * A LOCAL SIMULATION of a hosted payment gateway. It contacts nobody, reads no merchant credentials and moves no money:
 * the "gateway page" is a page of this application on which the buyer picks the outcome. The callback it produces is
 * signed, so the amount, order, attempt and outcome cannot be altered afterwards, and PaymentService applies each
 * attempt once. Whoever may open the page can choose "success", which is why these gateways are off by default and
 * must never be enabled where an order has real value.
 */
public abstract class SimulatedGateway implements HostedPaymentGateway {
    private static final String TRANSACTION_PREFIX = "SIM-";

    private final CallbackSigner signer;

    SimulatedGateway(CallbackSigner signer) {
        this.signer = signer;
    }

    /** The name shown to people, e.g. bKash. */
    public abstract String displayName();

    /** Always PENDING: the buyer decides on the simulated page, or an admin settles the payment by hand. */
    @Override
    public PaymentResult charge(PaymentRequest request) {
        return new PaymentResult(PaymentStatus.PENDING);
    }

    @Override
    public Optional<String> checkoutPath(UUID orderId) {
        return Optional.of("/buyer/orders/" + orderId + "/sandbox-payment");
    }

    /**
     * Accepts the refund of a payment this simulation completed. A payment without such a transaction, one confirmed
     * by an admin for example, has nothing here to refund and is returned by hand.
     */
    @Override
    public RefundResult refund(RefundRequest request) {
        String transaction = request.transactionId();
        if (transaction == null || !transaction.startsWith(TRANSACTION_PREFIX + name() + "-")) {
            return RefundResult.manual();
        }
        // The same idempotency key always gives the same reference.
        return RefundResult.accepted(TRANSACTION_PREFIX + "RF-"
                + signer.sign("refund", name(), request.idempotencyKey()).substring(0, 20));
    }

    /** The simulated provider's side: the signed form fields reporting this outcome for one payment attempt. */
    Map<String, String> signedCallback(UUID orderId, long attempt, BigDecimal amount, GatewayCallback.Outcome outcome) {
        String transaction = outcome == GatewayCallback.Outcome.SUCCESS
                ? TRANSACTION_PREFIX + name() + "-" + UUID.randomUUID() : "";
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("gateway", name());
        fields.put("attempt", Long.toString(attempt));
        fields.put("amount", amount.toPlainString());
        fields.put("outcome", outcome.name());
        fields.put("transactionId", transaction);
        fields.put("expires", Long.toString(signer.expiry()));
        fields.put("signature", signer.sign(signedParts(orderId, fields)));
        return fields;
    }

    @Override
    public Optional<GatewayCallback> verifyCallback(UUID orderId, Map<String, String> fields) {
        String signature = fields.get("signature");
        String[] parts = signedParts(orderId, fields);
        for (String part : parts) {
            if (part == null) {
                return Optional.empty();
            }
        }
        if (signature == null || !name().equals(fields.get("gateway")) || !signer.matches(signature, parts)) {
            return Optional.empty();
        }
        try {
            if (signer.expired(Long.parseLong(fields.get("expires")))) {
                return Optional.empty();
            }
            GatewayCallback.Outcome outcome = GatewayCallback.Outcome.valueOf(fields.get("outcome"));
            String transaction = fields.get("transactionId");
            return Optional.of(new GatewayCallback(name(), Long.parseLong(fields.get("attempt")),
                    new BigDecimal(fields.get("amount")), outcome, transaction.isEmpty() ? null : transaction));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Everything that is signed. The order id comes from the route, so a callback cannot be moved to another order. */
    private static String[] signedParts(UUID orderId, Map<String, String> fields) {
        return new String[] {fields.get("gateway"), orderId.toString(), fields.get("attempt"), fields.get("amount"),
                fields.get("outcome"), fields.get("transactionId"), fields.get("expires")};
    }
}
