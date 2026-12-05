package com.example.EPustok.notification;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** The notification page. Any signed-in account, own notifications only. */
@Controller
@RequestMapping("/notifications")
public class NotificationController {
    private final NotificationService notifications;

    public NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping
    public String page(Authentication authentication, @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("notifications", notifications.page(authentication.getName(), page));
        return "notifications";
    }

    @PostMapping("/{id}/read")
    public String read(Authentication authentication, @PathVariable long id,
                       @RequestParam(defaultValue = "0") int page) {
        notifications.markRead(authentication.getName(), id);
        // page only builds the return link; an out-of-range value falls back to the first page.
        int back = page > 0 && page <= NotificationService.MAX_PAGE ? page : 0;
        return back == 0 ? "redirect:/notifications" : "redirect:/notifications?page=" + back;
    }

    @PostMapping("/read-all")
    public String readAll(Authentication authentication) {
        notifications.markAllRead(authentication.getName());
        return "redirect:/notifications";
    }
}
