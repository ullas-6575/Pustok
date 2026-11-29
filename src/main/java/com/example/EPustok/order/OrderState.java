package com.example.EPustok.order;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * State pattern for an order and for each seller shipment. Every constant is a state object that declares its own
 * legal transitions, who may cancel or refund from it, and what entering it means for stock. OrderTracking,
 * ShipmentService, OrderRefunds, cancellation and the pages all ask these states, so a button is only offered when
 * the matching action is legal.
 *
 * <pre>
 * state            next                        refund of a completed payment
 * PLACED           PROCESSING, CANCELLED       cancels the shipment (goods never left: stock returns)
 * PROCESSING       SHIPPED, CANCELLED          cancels the shipment (goods never left: stock returns)
 * SHIPPED          DELIVERED, DELIVERY_FAILED  refused: the outcome is not known yet
 * DELIVERY_FAILED  RETURNED                    money only (stock stays out until the parcel is back)
 * DELIVERED        final                       money only (the buyer keeps the goods: stock unchanged)
 * RETURNED         final                       money only (stock returned when it became RETURNED)
 * CANCELLED        final                       money only (stock returned when it became CANCELLED)
 * </pre>
 *
 * Cash on delivery money is only collected for DELIVERED shipments, so only those can be refunded.
 */
public enum OrderState {
    PLACED {
        @Override public Set<OrderState> allowedNext() { return states(PROCESSING, CANCELLED); }
        @Override public Optional<OrderState> nextStep() { return Optional.of(PROCESSING); }
        @Override public boolean buyerMayCancel() { return true; }
        @Override public RefundRule refundRule() { return RefundRule.CANCELS_SHIPMENT; }
        @Override public boolean isOpen() { return true; }
    },
    PROCESSING {
        @Override public Set<OrderState> allowedNext() { return states(SHIPPED, CANCELLED); }
        @Override public Optional<OrderState> nextStep() { return Optional.of(SHIPPED); }
        @Override public boolean requiresPaymentToEnter() { return true; }
        @Override public RefundRule refundRule() { return RefundRule.CANCELS_SHIPMENT; }
        @Override public boolean isOpen() { return true; }
    },
    SHIPPED {
        @Override public Set<OrderState> allowedNext() { return states(DELIVERED, DELIVERY_FAILED); }
        @Override public Optional<OrderState> nextStep() { return Optional.of(DELIVERED); }
        @Override public boolean requiresPaymentToEnter() { return true; }
        @Override public RefundRule refundRule() { return RefundRule.NOT_REFUNDABLE; }
        @Override public boolean isOpen() { return true; }
    },
    /** The parcel could not be delivered and is not back yet. */
    DELIVERY_FAILED {
        @Override public Set<OrderState> allowedNext() { return states(RETURNED); }
        @Override public Optional<OrderState> nextStep() { return Optional.of(RETURNED); }
    },
    DELIVERED {
        @Override public Set<OrderState> allowedNext() { return Set.of(); }
        @Override public boolean cashCollected() { return true; }
    },
    /** The undelivered parcel is back with the seller. */
    RETURNED {
        @Override public Set<OrderState> allowedNext() { return Set.of(); }
        @Override public boolean returnsStockOnEntry() { return true; }
    },
    CANCELLED {
        @Override public Set<OrderState> allowedNext() { return Set.of(); }
        @Override public boolean returnsStockOnEntry() { return true; }
    };

    /** What refunding a completed payment does to a shipment in a state. */
    public enum RefundRule { CANCELS_SHIPMENT, MONEY_ONLY, NOT_REFUNDABLE }

    public abstract Set<OrderState> allowedNext();

    public boolean canTransitionTo(OrderState target) {
        return allowedNext().contains(target);
    }

    /** The next fulfilment step offered as a button (cancellation and failed delivery excluded). Empty when final. */
    public Optional<OrderState> nextStep() {
        return Optional.empty();
    }

    /** The only state a status update can reach {@code target} from. Empty for PLACED and CANCELLED. */
    public static Optional<OrderState> stepBefore(OrderState target) {
        if (target == CANCELLED) {
            return Optional.empty();
        }
        return Arrays.stream(values()).filter(s -> s.canTransitionTo(target)).findFirst();
    }

    /** Entering this state needs a completed payment or cash on delivery. */
    public boolean requiresPaymentToEnter() {
        return false;
    }

    /** Entering this state puts the books back in stock and reopens used-book listings. Such states are final. */
    public boolean returnsStockOnEntry() {
        return false;
    }

    /** Fulfilment is still running: whether the goods will arrive is not known yet. */
    public boolean isOpen() {
        return false;
    }

    /** Cash on delivery was paid for a shipment in this state. */
    public boolean cashCollected() {
        return false;
    }

    public RefundRule refundRule() {
        return RefundRule.MONEY_ONLY;
    }

    public boolean buyerMayCancel() {
        return false;
    }

    public boolean adminMayCancel() {
        return canTransitionTo(CANCELLED);
    }

    /**
     * Order status derived from its shipments. While any shipment is open the order shows the least advanced open
     * one, and a paid order never shows PLACED. After that: DELIVERY_FAILED while a parcel is still on its way back,
     * otherwise DELIVERED if anything arrived, otherwise RETURNED, otherwise CANCELLED. Empty without shipments.
     */
    public static Optional<OrderState> ofShipments(Collection<OrderState> shipments, boolean paymentCompleted) {
        if (shipments.isEmpty()) {
            return Optional.empty();
        }
        Optional<OrderState> open = shipments.stream().filter(OrderState::isOpen).min(Comparator.naturalOrder());
        if (open.isPresent()) {
            return Optional.of(open.get() == PLACED && paymentCompleted ? PROCESSING : open.get());
        }
        for (OrderState state : List.of(DELIVERY_FAILED, DELIVERED, RETURNED)) {
            if (shipments.contains(state)) {
                return Optional.of(state);
            }
        }
        return Optional.of(CANCELLED);
    }

    private static Set<OrderState> states(OrderState first, OrderState... rest) {
        return Collections.unmodifiableSet(EnumSet.of(first, rest));
    }
}
