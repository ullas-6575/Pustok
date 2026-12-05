package com.example.EPustok.notification;

import java.util.List;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Stores notifications in their own transaction, then passes the newly stored ones to every sender. */
@Service
public class NotificationDelivery {
    private final NotificationStore store;
    private final List<AbstractNotificationSender> senders;
    private final TransactionTemplate transaction;

    public NotificationDelivery(NotificationStore store, List<AbstractNotificationSender> senders,
                                PlatformTransactionManager transactions) {
        this.store = store;
        this.senders = List.copyOf(senders);
        this.transaction = new TransactionTemplate(transactions);
        // The business transaction has already committed, so this write must start its own.
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Repeating an event stores and sends nothing new. */
    public void deliver(Supplier<List<NotificationMessage>> compose) {
        List<NotificationMessage> stored = transaction.execute(
                status -> compose.get().stream().filter(store::insertIfAbsent).toList());
        // Sent only after the rows are committed.
        stored.forEach(message -> senders.forEach(sender -> sender.send(message)));
    }
}
