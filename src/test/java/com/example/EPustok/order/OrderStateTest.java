package com.example.EPustok.order;

import static com.example.EPustok.order.OrderState.CANCELLED;
import static com.example.EPustok.order.OrderState.DELIVERED;
import static com.example.EPustok.order.OrderState.DELIVERY_FAILED;
import static com.example.EPustok.order.OrderState.PLACED;
import static com.example.EPustok.order.OrderState.PROCESSING;
import static com.example.EPustok.order.OrderState.RETURNED;
import static com.example.EPustok.order.OrderState.SHIPPED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.EPustok.payment.PaymentRecord;
import com.example.EPustok.payment.PaymentStatus;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OrderStateTest {

    private static PaymentRecord payment(String gateway, PaymentStatus status) {
        return new PaymentRecord(UUID.randomUUID(), gateway, BigDecimal.TEN, status, "key");
    }

    @Test void onlyTheListedTransitionsAreAllowed() {
        Map<OrderState, Set<OrderState>> allowed = Map.of(
                PLACED, Set.of(PROCESSING, CANCELLED),
                PROCESSING, Set.of(SHIPPED, CANCELLED),
                SHIPPED, Set.of(DELIVERED, DELIVERY_FAILED),
                DELIVERY_FAILED, Set.of(RETURNED),
                DELIVERED, Set.of(),
                RETURNED, Set.of(),
                CANCELLED, Set.of());
        for (OrderState from : OrderState.values()) {
            for (OrderState to : OrderState.values()) {
                assertEquals(allowed.get(from).contains(to), from.canTransitionTo(to), from + " to " + to);
            }
        }
        assertEquals(Optional.of(PLACED), OrderState.stepBefore(PROCESSING));
        assertEquals(Optional.of(SHIPPED), OrderState.stepBefore(DELIVERED));
        assertEquals(Optional.of(SHIPPED), OrderState.stepBefore(DELIVERY_FAILED));
        assertEquals(Optional.of(DELIVERY_FAILED), OrderState.stepBefore(RETURNED));
        assertEquals(Optional.empty(), OrderState.stepBefore(PLACED));
        assertEquals(Optional.empty(), OrderState.stepBefore(CANCELLED));
        assertEquals(Optional.of(DELIVERED), SHIPPED.nextStep());
        assertTrue(PLACED.buyerMayCancel());
        assertFalse(PROCESSING.buyerMayCancel());
        assertTrue(PROCESSING.adminMayCancel());
        assertFalse(SHIPPED.adminMayCancel());
    }

    @Test void eachStateDeclaresItsRefundAndStockRules() {
        for (OrderState state : OrderState.values()) {
            var rule = switch (state) {
                case PLACED, PROCESSING -> OrderState.RefundRule.CANCELS_SHIPMENT;
                case SHIPPED -> OrderState.RefundRule.NOT_REFUNDABLE;
                case DELIVERY_FAILED, DELIVERED, RETURNED, CANCELLED -> OrderState.RefundRule.MONEY_ONLY;
            };
            assertEquals(rule, state.refundRule(), state.name());
            assertEquals(state == RETURNED || state == CANCELLED, state.returnsStockOnEntry(), state.name());
            assertEquals(state == PLACED || state == PROCESSING || state == SHIPPED, state.isOpen(), state.name());
            assertEquals(state == DELIVERED, state.cashCollected(), state.name());
            // Stock returns only on entering a final state, so it cannot happen twice.
            assertTrue(!state.returnsStockOnEntry() || state.allowedNext().isEmpty(), state.name());
        }
    }

    @Test void orderStatusIsTheLeastAdvancedShipment() {
        assertEquals(Optional.of(PLACED), OrderState.ofShipments(List.of(SHIPPED, PLACED), false));
        assertEquals(Optional.of(PROCESSING), OrderState.ofShipments(List.of(SHIPPED, PLACED), true));
        assertEquals(Optional.of(SHIPPED), OrderState.ofShipments(List.of(DELIVERED, SHIPPED), false));
        assertEquals(Optional.of(SHIPPED), OrderState.ofShipments(List.of(RETURNED, SHIPPED, CANCELLED), false));
        assertEquals(Optional.of(DELIVERY_FAILED), OrderState.ofShipments(List.of(DELIVERED, DELIVERY_FAILED), false));
        assertEquals(Optional.of(DELIVERED), OrderState.ofShipments(List.of(RETURNED, DELIVERED, CANCELLED), false));
        assertEquals(Optional.of(RETURNED), OrderState.ofShipments(List.of(RETURNED, CANCELLED), true));
        assertEquals(Optional.of(CANCELLED), OrderState.ofShipments(List.of(CANCELLED), false));
        assertEquals(Optional.empty(), OrderState.ofShipments(List.of(), true));
    }

    @Test void refundsAreOfferedOnlyWhereTheyCanSucceed() {
        var unshipped = OrderActions.of("PROCESSING", List.of("PROCESSING", "PLACED"), payment("MOCK", PaymentStatus.COMPLETED));
        assertTrue(unshipped.canCancelAndRefund());
        var shipped = OrderActions.of("PLACED", List.of("SHIPPED", "PLACED"), payment("MOCK", PaymentStatus.COMPLETED));
        assertFalse(shipped.canCancelAndRefund());
        assertFalse(shipped.refundable().contains("SHIPPED"));
        assertTrue(shipped.refundable().contains("PLACED"));
        assertEquals(Set.of("SHIPPED"), shipped.deliveryFailable());
        var cash = OrderActions.of("DELIVERED", List.of("DELIVERED", "RETURNED"), payment("COD", PaymentStatus.COMPLETED));
        assertEquals(Set.of("DELIVERED"), cash.refundable());
        assertFalse(cash.canCancelAndRefund());
        for (var status : List.of(PaymentStatus.PENDING, PaymentStatus.FAILED, PaymentStatus.REFUNDED)) {
            var none = OrderActions.of("PROCESSING", List.of("PROCESSING"), payment("MOCK", status));
            assertTrue(none.refundable().isEmpty(), status.name());
            assertFalse(none.canCancelAndRefund(), status.name());
        }
    }

    @Test void aReturnedOrCancelledShipmentDoesNotStopTheOthersMovingTogether() {
        var actions = OrderActions.of("SHIPPED", List.of("SHIPPED", "CANCELLED"), payment("MOCK", PaymentStatus.COMPLETED));
        assertEquals("DELIVERED", actions.nextStatus());
        assertEquals("RETURNED",
                OrderActions.of("DELIVERY_FAILED", List.of("DELIVERY_FAILED"), payment("COD", PaymentStatus.FAILED)).nextStatus());
    }

    @Test void unpaidOnlineOrderOffersNoFulfilmentStep() {
        var actions = OrderActions.of("PLACED", List.of("PLACED"), payment("BKASH", PaymentStatus.PENDING));
        assertNull(actions.nextStatus());
        assertTrue(actions.shipmentNext().isEmpty());
        assertTrue(actions.canSettlePayment());
        assertFalse(actions.canPay());
        assertTrue(actions.buyerCanCancel());
    }

    @Test void paidOrderOffersTheShipmentsNextStepAndNoCancel() {
        var actions = OrderActions.of("PROCESSING", List.of("PLACED", "PLACED"), payment("MOCK", PaymentStatus.COMPLETED));
        assertEquals("PROCESSING", actions.nextStatus());
        assertFalse(actions.buyerCanCancel());
        assertFalse(actions.adminCanCancel());
    }

    @Test void mixedShipmentsOfferOnlyPerShipmentSteps() {
        var actions = OrderActions.of("PLACED", List.of("PROCESSING", "PLACED"), payment("COD", PaymentStatus.PENDING));
        assertNull(actions.nextStatus());
        assertEquals(Map.of("PLACED", "PROCESSING", "PROCESSING", "SHIPPED"), actions.shipmentNext());
        assertFalse(actions.buyerCanCancel());
        assertTrue(actions.adminCanCancel(), "nothing is shipped yet, so an admin may still cancel");
        assertFalse(OrderActions.of("PLACED", List.of("SHIPPED", "PLACED"), payment("COD", PaymentStatus.PENDING)).adminCanCancel());
    }
}
