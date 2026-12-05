package com.example.EPustok.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class NotificationSenderTest {

    private static final NotificationMessage MESSAGE = NotificationMessage.builder()
            .recipientId(42L)
            .type(NotificationType.EXCHANGE_ACCEPTED)
            .reference("9")
            .title("Exchange offer accepted")
            .body("Your offer of \"secret-title-for-test\" was accepted.")
            .build();

    /** Records each step of the template. */
    private static class RecordingSender extends AbstractNotificationSender {
        final List<String> steps = new ArrayList<>();
        boolean supported = true;
        boolean broken;

        @Override protected boolean supports(NotificationMessage m) { steps.add("supports"); return supported; }
        @Override protected String format(NotificationMessage m) { steps.add("format"); return "formatted " + m.reference(); }
        @Override protected void deliver(NotificationMessage m, String content) {
            steps.add("deliver " + content);
            if (broken) {
                throw new IllegalStateException("channel down");
            }
        }
        @Override protected String channel() { return "recording"; }
        @Override protected void onDelivered(NotificationMessage m) { steps.add("delivered"); }
        @Override protected void onFailure(NotificationMessage m, RuntimeException e) { steps.add("failed"); }
    }

    @Test void templateRunsTheHooksInOrder() {
        var sender = new RecordingSender();

        assertTrue(sender.send(MESSAGE));
        assertEquals(List.of("supports", "format", "deliver formatted 9", "delivered"), sender.steps);
    }

    @Test void unsupportedMessageIsNeitherFormattedNorDelivered() {
        var sender = new RecordingSender();
        sender.supported = false;

        assertFalse(sender.send(MESSAGE));
        assertEquals(List.of("supports"), sender.steps);
    }

    @Test void deliveryFailureIsContainedAndReported() {
        var sender = new RecordingSender();
        sender.broken = true;

        assertFalse(sender.send(MESSAGE));
        assertEquals(List.of("supports", "format", "deliver formatted 9", "failed"), sender.steps);
    }

    @Test void logAndEmailStubLogTheEventButNeverTheText(CapturedOutput output) {
        assertTrue(new LogNotificationSender().send(MESSAGE));
        assertTrue(new EmailNotificationSender().send(MESSAGE));

        assertTrue(output.getOut().contains("EXCHANGE_ACCEPTED stored for user 42"));
        assertTrue(output.getOut().contains("Email stub (not sent): EXCHANGE_ACCEPTED for user 42"));
        assertFalse(output.getOut().contains("secret-title-for-test"));
    }

    @Test void emailStubFormatsASubjectLine() {
        assertTrue(new EmailNotificationSender().format(MESSAGE)
                .startsWith("Subject: [Pustok] Exchange offer accepted\n\n"));
    }

    @Test void builderRejectsAnIncompleteMessage() {
        assertThrows(NullPointerException.class, () -> NotificationMessage.builder().recipientId(1L).build());
    }
}
