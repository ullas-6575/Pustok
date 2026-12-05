package com.example.EPustok.notification;

import java.time.Instant;
import lombok.Builder;

/** One notification as shown to its owner, on the page and in the JSON API. */
@Builder
public record NotificationView(long id, NotificationType type, String title, String message, String link,
                               Instant createdAt, boolean read) {}
