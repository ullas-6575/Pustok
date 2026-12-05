package com.example.EPustok.notification;

import com.example.EPustok.market.ExchangeAcceptedEvent;
import com.example.EPustok.order.OrderPlacedEvent;
import com.example.EPustok.order.OrderState;
import com.example.EPustok.order.RefundIssuedEvent;
import com.example.EPustok.order.ShipmentProblemEvent;
import com.example.EPustok.payment.PaymentCompletedEvent;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Observer pattern: the order, payment and market modules publish events and know nothing about this listener. It runs
 * only after the publishing transaction commits, so a rolled-back checkout, payment or accept notifies nobody.
 */
@Component
public class NotificationEventListener {
    private final NotificationDispatcher dispatcher;
    private final NotificationComposer composer;

    public NotificationEventListener(NotificationDispatcher dispatcher, NotificationComposer composer) {
        this.dispatcher = dispatcher;
        this.composer = composer;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(OrderPlacedEvent event) {
        dispatcher.dispatch("placed order " + event.orderId(), () -> composer.orderPlaced(event.orderId()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(PaymentCompletedEvent event) {
        dispatcher.dispatch("payment of order " + event.orderId(), () -> composer.paymentCompleted(event.orderId()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(ShipmentProblemEvent event) {
        dispatcher.dispatch("a shipment of order " + event.orderId(), () -> composer.shipmentProblem(event.orderId(),
                event.sellerId(), event.status() == OrderState.RETURNED));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(RefundIssuedEvent event) {
        dispatcher.dispatch("a refund of order " + event.orderId(),
                () -> composer.refundIssued(event.orderId(), event.sellerId()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(ExchangeAcceptedEvent event) {
        dispatcher.dispatch("accepted offer " + event.offerId(), () -> composer.exchangeAccepted(event.offerId()));
    }
}
