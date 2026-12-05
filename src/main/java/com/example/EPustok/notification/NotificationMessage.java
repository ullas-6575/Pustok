package com.example.EPustok.notification;

import java.util.Objects;
import lombok.Builder;

/**
 * A notification about to be stored and sent (Builder pattern, via Lombok). The recipient, type and reference together
 * identify the event: the database keeps at most one notification for each combination.
 */
@Builder
public record NotificationMessage(long recipientId, NotificationType type, String reference, String title, String body) {
    public NotificationMessage {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(body, "body");
    }
}
