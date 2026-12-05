package com.example.EPustok.notification;

import java.util.List;

/** One page of the signed-in user's notifications, newest first. unread counts all pages. */
public record NotificationPage(List<NotificationView> items, int page, int size, long totalItems, int totalPages,
                               long unread) {}
