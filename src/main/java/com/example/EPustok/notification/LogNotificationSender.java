package com.example.EPustok.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Writes one application log line per notification, without its text. */
@Component
@Order(1)
public class LogNotificationSender extends AbstractNotificationSender {
    private static final Logger log = LoggerFactory.getLogger(LogNotificationSender.class);

    @Override
    protected void deliver(NotificationMessage message, String content) {
        log.info("Notification {} stored for user {} (reference {})", message.type(), message.recipientId(),
                message.reference());
    }

    @Override
    protected String channel() {
        return "log";
    }
}
