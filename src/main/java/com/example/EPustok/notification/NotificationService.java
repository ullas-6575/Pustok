package com.example.EPustok.notification;

import com.example.EPustok.identity.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** The signed-in user's own notifications. The owner is always taken from the login, never from the request. */
@Service
@Transactional
@PreAuthorize("isAuthenticated()")
public class NotificationService {
    static final int PAGE_SIZE = 20;
    static final int MAX_PAGE = 1_000_000;

    private final NotificationStore store;
    private final UserRepository users;

    public NotificationService(NotificationStore store, UserRepository users) {
        this.store = store;
        this.users = users;
    }

    @Transactional(readOnly = true)
    public NotificationPage page(String email, int page) {
        if (page < 0 || page > MAX_PAGE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page");
        }
        long user = uid(email);
        long total = store.count(user);
        int totalPages = (int) Math.min(Integer.MAX_VALUE, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        return new NotificationPage(store.page(user, PAGE_SIZE, (long) page * PAGE_SIZE), page, PAGE_SIZE, total,
                totalPages, store.unreadCount(user));
    }

    @Transactional(readOnly = true)
    public long unreadCount(String email) {
        return store.unreadCount(uid(email));
    }

    /** Another user's notification id is a 404, the same as an id that does not exist. */
    public void markRead(String email, long id) {
        if (!store.markRead(uid(email), id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found");
        }
    }

    public int markAllRead(String email) {
        return store.markAllRead(uid(email));
    }

    private long uid(String email) {
        return users.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .getId();
    }
}
