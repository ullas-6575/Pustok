package com.example.EPustok.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** Persistence transaction, idempotency and failure isolation, without a database. */
@ExtendWith(OutputCaptureExtension.class)
class NotificationDeliveryTest {

    private static NotificationMessage message(long user) {
        return NotificationMessage.builder().recipientId(user).type(NotificationType.ORDER_PLACED)
                .reference("order").title("Order placed").body("Body").build();
    }

    private final NotificationStore store = mock(NotificationStore.class);
    private final AbstractNotificationSender sender = mock(AbstractNotificationSender.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);

    private NotificationDelivery delivery() {
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return new NotificationDelivery(store, List.of(sender), transactions);
    }

    @Test void savesInANewTransactionAndSendsOnlyAfterCommit() {
        var first = message(1);
        when(store.insertIfAbsent(first)).thenReturn(true);

        delivery().deliver(() -> List.of(first));

        var definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactions).getTransaction(definition.capture());
        assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW, definition.getValue().getPropagationBehavior());
        var order = inOrder(store, transactions, sender);
        order.verify(store).insertIfAbsent(first);
        order.verify(transactions).commit(any(TransactionStatus.class));
        order.verify(sender).send(first);
    }

    @Test void alreadyRecordedEventIsNotSentAgain() {
        var fresh = message(1);
        var repeated = message(2);
        when(store.insertIfAbsent(fresh)).thenReturn(true);
        when(store.insertIfAbsent(repeated)).thenReturn(false);

        delivery().deliver(() -> List.of(fresh, repeated));

        verify(sender).send(fresh);
        verify(sender, never()).send(repeated);
    }

    @Test void dispatcherSwallowsAFailureAndKeepsWorkingWithoutLoggingRowValues(CapturedOutput output) throws Exception {
        var good = message(1);
        when(store.insertIfAbsent(good)).thenReturn(true);
        var dispatcher = new NotificationDispatcher(delivery());
        try {
            dispatcher.dispatch("broken event", () -> {
                throw new DataIntegrityViolationException("Failing row contains (private-row-value)");
            });
            dispatcher.dispatch("good event", () -> List.of(good));

            assertTrue(dispatcher.awaitIdle(Duration.ofSeconds(5)));
            verify(sender).send(good);
            assertTrue(output.getOut().contains("Notifications for broken event were not saved: DataIntegrityViolationException"));
            assertTrue(!output.getOut().contains("private-row-value"));
        } finally {
            dispatcher.destroy();
        }
    }

    @Test void dispatchAfterShutdownDoesNotThrow() throws Exception {
        var dispatcher = new NotificationDispatcher(delivery());
        dispatcher.destroy();

        dispatcher.dispatch("late event", List::of);
        verify(store, never()).insertIfAbsent(any());
    }
}
