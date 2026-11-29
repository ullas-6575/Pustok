package com.example.EPustok.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.EPustok.support.WebIT;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Two users buy from each other at the same moment. Locking the buyer row FOR UPDATE deadlocks here, because each
 * order's foreign keys need a key-share lock on the other user's row. Every checkout must succeed.
 */
class CrossPurchaseConcurrencyIT extends WebIT {
    private static final int ROUNDS = 25;

    @Autowired CheckoutService checkout;
    @Autowired OrderTracking tracking;

    @Test void crossPurchasesAndCrossCancellationsDoNotDeadlock() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < ROUNDS; round++) {
                Person a = seller();
                Person b = seller();
                long bookA = book(a, unique("a"), "10.00", 3);
                long bookB = book(b, unique("b"), "10.00", 3);
                cartBook(a, bookB, 1);
                cartBook(b, bookA, 1);
                cartListing(a, resell(b, unique("used-b"), "5.00"));
                cartListing(b, resell(a, unique("used-a"), "5.00"));

                CountDownLatch go = new CountDownLatch(1);
                Future<UUID> first = pool.submit(() -> place(a, go));
                Future<UUID> second = pool.submit(() -> place(b, go));
                go.countDown();
                UUID orderA = first.get(30, TimeUnit.SECONDS);
                UUID orderB = second.get(30, TimeUnit.SECONDS);
                assertEquals(2, stock(bookA));
                assertEquals(2, stock(bookB));

                // Cancel both at once while each user also checks out the other's book again.
                cartBook(a, bookB, 1);
                cartBook(b, bookA, 1);
                CountDownLatch cancel = new CountDownLatch(1);
                ExecutorService four = Executors.newFixedThreadPool(4);
                try {
                    var tasks = java.util.List.of(
                            four.submit(() -> cancel(a, orderA, cancel)),
                            four.submit(() -> cancel(b, orderB, cancel)),
                            four.submit(() -> place(a, cancel)),
                            four.submit(() -> place(b, cancel)));
                    cancel.countDown();
                    for (Future<UUID> task : tasks) {
                        assertTrue(task.get(30, TimeUnit.SECONDS) != null);
                    }
                } finally {
                    four.shutdownNow();
                }
                assertEquals(2, stock(bookA));
                assertEquals(2, stock(bookB));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private UUID place(Person buyer, CountDownLatch go) throws InterruptedException {
        go.await();
        return as(buyer, () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka", UUID.randomUUID()));
    }

    private UUID cancel(Person buyer, UUID order, CountDownLatch go) throws InterruptedException {
        go.await();
        run(buyer, () -> tracking.cancel(buyer.email(), order));
        return order;
    }
}
