package com.example.EPustok.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Supplies the unread count shown in the top navigation. Anonymous users get 0. A failed count is logged and shown
 * as 0 so the page still renders.
 */
@ControllerAdvice
public class UnreadNotificationAdvice {
    private static final Logger log = LoggerFactory.getLogger(UnreadNotificationAdvice.class);

    private final NotificationService notifications;

    public UnreadNotificationAdvice(NotificationService notifications) {
        this.notifications = notifications;
    }

    @ModelAttribute("unreadNotifications")
    public long unreadNotifications(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return 0;
        }
        try {
            return notifications.unreadCount(authentication.getName());
        } catch (RuntimeException e) {
            log.warn("Could not load the unread notification count: {}", e.getClass().getSimpleName());
            return 0;
        }
    }
}
