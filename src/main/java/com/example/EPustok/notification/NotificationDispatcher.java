package com.example.EPustok.notification;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * Runs notification work on one background thread, so it can neither fail nor delay the request that caused it. An
 * after-commit callback still holds the request's database connection; saving on that thread would need a second
 * connection per request and could exhaust the pool under load. Work still queued when the process dies is lost.
 */
@Component
public class NotificationDispatcher implements DisposableBean {
    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);
    static final int QUEUE_CAPACITY = 1000;

    private final NotificationDelivery delivery;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(QUEUE_CAPACITY), task -> {
                Thread thread = new Thread(task, "notification-worker");
                thread.setDaemon(true);
                return thread;
            });

    public NotificationDispatcher(NotificationDelivery delivery) {
        this.delivery = delivery;
    }

    /** Queues the notifications of one event. Never throws. what describes the event for the log. */
    public void dispatch(String what, Supplier<List<NotificationMessage>> compose) {
        try {
            worker.execute(() -> {
                try {
                    delivery.deliver(compose);
                } catch (RuntimeException e) {
                    // The exception message can quote row values, so only its class is logged.
                    log.warn("Notifications for {} were not saved: {}", what, e.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException e) {
            log.warn("Notifications for {} were dropped: the queue is full or the application is stopping", what);
        }
    }

    /** Waits until everything queued before this call has finished. Returns false on timeout. */
    public boolean awaitIdle(Duration timeout) {
        try {
            worker.submit(() -> { }).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return true;
        } catch (TimeoutException | ExecutionException | RejectedExecutionException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Override
    public void destroy() throws InterruptedException {
        worker.shutdown();
        if (!worker.awaitTermination(10, TimeUnit.SECONDS)) {
            log.warn("Stopping with {} notification task(s) unfinished", worker.shutdownNow().size());
        }
    }
}
