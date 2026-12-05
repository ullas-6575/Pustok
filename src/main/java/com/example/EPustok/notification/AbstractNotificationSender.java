package com.example.EPustok.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Template Method pattern: send() fixes the steps of sending a notification (filter, format, deliver, record the
 * outcome) and subclasses fill in the steps. A failing sender is contained here, so the others still run.
 * Logs name the channel, type and user id only: never message text or contact details.
 */
public abstract class AbstractNotificationSender {
    private static final Logger log = LoggerFactory.getLogger(AbstractNotificationSender.class);

    /** The template method. Returns true when the channel accepted the message. */
    public final boolean send(NotificationMessage message) {
        try {
            if (!supports(message)) {
                return false;
            }
            deliver(message, format(message));
        } catch (RuntimeException e) {
            onFailure(message, e);
            return false;
        }
        onDelivered(message);
        return true;
    }

    /** Hook: whether this channel sends this message. */
    protected boolean supports(NotificationMessage message) {
        return true;
    }

    /** Hook: the content in the form this channel needs. */
    protected String format(NotificationMessage message) {
        return message.title() + ": " + message.body();
    }

    /** Required step: hand the content to the channel. */
    protected abstract void deliver(NotificationMessage message, String content);

    /** Short channel name used in logs. */
    protected abstract String channel();

    /** Hook: called after a successful delivery. */
    protected void onDelivered(NotificationMessage message) {
        log.debug("{} notification {} delivered to user {}", channel(), message.type(), message.recipientId());
    }

    /** Hook: called when filtering, formatting or delivery throws. Only the exception class is logged. */
    protected void onFailure(NotificationMessage message, RuntimeException error) {
        log.warn("{} notification {} for user {} failed: {}", channel(), message.type(), message.recipientId(),
                error.getClass().getSimpleName());
    }
}
