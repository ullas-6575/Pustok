package com.example.EPustok.notification;

import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SQL for notification_notifications. Every read and update is scoped to one owner's user id. */
@Repository
public class NotificationStore {
    private final JdbcTemplate jdbc;

    public NotificationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns false, writing nothing, when this event was already recorded for this recipient. */
    public boolean insertIfAbsent(NotificationMessage m) {
        return jdbc.update(
                "INSERT INTO notification_notifications(user_id,type,reference,title,message) VALUES (?,?,?,?,?) ON CONFLICT (user_id,type,reference) DO NOTHING",
                m.recipientId(), m.type().name(), m.reference(), m.title(), m.body()) == 1;
    }

    public List<NotificationView> page(long userId, int limit, long offset) {
        return jdbc.query(
                "SELECT id,type,reference,title,message,created_at,read_at IS NOT NULL FROM notification_notifications WHERE user_id=? ORDER BY id DESC LIMIT ? OFFSET ?",
                (r, n) -> {
                    NotificationType type = NotificationType.valueOf(r.getString(2));
                    return NotificationView.builder()
                            .id(r.getLong(1))
                            .type(type)
                            .link(type.link(r.getString(3)))
                            .title(r.getString(4))
                            .message(r.getString(5))
                            .createdAt(r.getObject(6, OffsetDateTime.class).toInstant())
                            .read(r.getBoolean(7))
                            .build();
                },
                userId, limit, offset);
    }

    public long count(long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification_notifications WHERE user_id=?", Long.class, userId);
    }

    public long unreadCount(long userId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification_notifications WHERE user_id=? AND read_at IS NULL", Long.class, userId);
    }

    /** Returns false when the user owns no notification with this id. Reading it again keeps the first read time. */
    public boolean markRead(long userId, long id) {
        return jdbc.update(
                "UPDATE notification_notifications SET read_at=COALESCE(read_at,CURRENT_TIMESTAMP) WHERE id=? AND user_id=?",
                id, userId) == 1;
    }

    public int markAllRead(long userId) {
        return jdbc.update(
                "UPDATE notification_notifications SET read_at=CURRENT_TIMESTAMP WHERE user_id=? AND read_at IS NULL", userId);
    }
}
