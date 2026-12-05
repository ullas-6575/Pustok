package com.example.EPustok.notification;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** JSON notifications for the caller. Cookie clients send a CSRF token on POST; Bearer clients do not need one. */
@RestController
@RequestMapping("/api/notifications")
public class NotificationApiController {
    private final NotificationService notifications;

    public NotificationApiController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping
    public NotificationPage list(Authentication authentication, @RequestParam(defaultValue = "0") int page) {
        return notifications.page(authentication.getName(), page);
    }

    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(Authentication authentication, @PathVariable long id) {
        notifications.markRead(authentication.getName(), id);
    }

    @PostMapping("/read-all")
    public Map<String, Integer> readAll(Authentication authentication) {
        return Map.of("updated", notifications.markAllRead(authentication.getName()));
    }
}
