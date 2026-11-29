package com.example.EPustok.order;

import com.example.EPustok.payment.PaymentRecord;
import com.example.EPustok.payment.PaymentStatus;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What the order pages may offer, derived from the order status, its shipment states and its payment. The services
 * enforce the same OrderState rules, so an offered action does not fail unless the order changed in the meantime.
 *
 * @param nextStatus         status every shipment still being fulfilled can move to together, or null
 * @param shipmentNext       current shipment status to the status it may move to; statuses with no legal step are absent
 * @param deliveryFailable   shipment statuses from which a failed delivery can be reported
 * @param refundable         shipment statuses an admin may refund (each shipment at most once)
 * @param canCancelAndRefund the whole paid order can be cancelled with a refund: nothing left to give back has shipped
 */
public record OrderActions(
        boolean buyerCanCancel,
        boolean adminCanCancel,
        boolean canPay,
        boolean canSettlePayment,
        String nextStatus,
        Map<String, String> shipmentNext,
        Set<String> deliveryFailable,
        Set<String> refundable,
        boolean canCancelAndRefund) {

    static OrderActions of(String orderStatus, Collection<String> shipmentStatuses, PaymentRecord payment) {
        OrderState order = OrderState.valueOf(orderStatus);
        List<OrderState> shipments = shipmentStatuses.stream().filter(Objects::nonNull).map(OrderState::valueOf).toList();
        boolean completed = payment != null && payment.status() == PaymentStatus.COMPLETED;
        boolean everCompleted = completed || (payment != null && payment.status() == PaymentStatus.REFUNDED);
        boolean cash = payment != null && "COD".equals(payment.gateway());
        boolean fulfillable = everCompleted || cash;

        boolean buyerCancel = !everCompleted && order.buyerMayCancel() && !shipments.isEmpty()
                && shipments.stream().allMatch(OrderState::buyerMayCancel);
        boolean adminCancel = !everCompleted && order.adminMayCancel() && !shipments.isEmpty()
                && shipments.stream().allMatch(OrderState::adminMayCancel);
        boolean unpaidAndOpen = order == OrderState.PLACED;
        boolean canPay = unpaidAndOpen && (payment == null || payment.status() == PaymentStatus.FAILED);
        boolean canSettle = unpaidAndOpen && payment != null && payment.status() == PaymentStatus.PENDING && !cash;

        Map<OrderState, OrderState> steps = new EnumMap<>(OrderState.class);
        for (OrderState state : shipments) {
            state.nextStep()
                    .filter(next -> fulfillable || !next.requiresPaymentToEnter())
                    .ifPresent(next -> steps.put(state, next));
        }
        Map<String, String> shipmentNext = new HashMap<>();
        steps.forEach((from, to) -> shipmentNext.put(from.name(), to.name()));
        List<OrderState> live = shipments.stream().filter(s -> !s.returnsStockOnEntry()).toList();
        String all = live.stream().distinct().count() == 1 ? shipmentNext.get(live.get(0).name()) : null;

        Set<String> failable = shipments.stream()
                .filter(s -> s.canTransitionTo(OrderState.DELIVERY_FAILED))
                .map(Enum::name).collect(Collectors.toSet());
        Set<String> refundable = !completed ? Set.of() : Arrays.stream(OrderState.values())
                .filter(s -> s.refundRule() != OrderState.RefundRule.NOT_REFUNDABLE)
                .filter(s -> !cash || s.cashCollected())
                .map(Enum::name).collect(Collectors.toSet());
        boolean cancelAndRefund = completed && !cash
                && shipments.stream().anyMatch(s -> s.refundRule() == OrderState.RefundRule.CANCELS_SHIPMENT)
                && shipments.stream().allMatch(s -> s.refundRule() == OrderState.RefundRule.CANCELS_SHIPMENT
                        || s == OrderState.CANCELLED);
        return new OrderActions(buyerCancel, adminCancel, canPay, canSettle, all, shipmentNext, failable, refundable,
                cancelAndRefund);
    }
}
