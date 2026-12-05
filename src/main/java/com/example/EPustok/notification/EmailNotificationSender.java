package com.example.EPustok.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Email channel stub. No SMTP server is configured and nothing leaves the application: it formats the mail and logs
 * that it would have been sent. The recipient's address is deliberately not looked up or logged.
 */
@Component
@Order(2)
public class EmailNotificationSender extends AbstractNotificationSender {
    private static final Logger log = LoggerFactory.getLogger(EmailNotificationSender.class);

    @Override
    protected String format(NotificationMessage message) {
        return "Subject: [Pustok] " + message.title() + "\n\n" + message.body();
    }

    @Override
    protected void deliver(NotificationMessage message, String content) {
        log.info("Email stub (not sent): {} for user {}, {} characters", message.type(), message.recipientId(),
                content.length());
    }

    @Override
    protected String channel() {
        return "email-stub";
    }
}
