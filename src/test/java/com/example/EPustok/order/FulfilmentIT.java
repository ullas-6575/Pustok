package com.example.EPustok.order;

import com.example.EPustok.notification.NotificationDispatcher;
import com.example.EPustok.payment.PaymentService;
import com.example.EPustok.support.WebIT;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A two-seller order on real PostgreSQL, and helpers to move it and to run actions at the same moment. */
@TestPropertySource(properties = {"payment.mock-enabled=true", "payment.bkash-enabled=true", "payment.nagad-enabled=true"})
abstract class FulfilmentIT extends WebIT {

    @Autowired CheckoutService checkout;
    @Autowired PaymentService payments;
    @Autowired OrderTracking tracking;
    @Autowired ShipmentService shipments;
    @Autowired OrderRefunds refunds;
    @Autowired NotificationDispatcher dispatcher;

    /**
     * Two copies of a new book (200.00, stock 5 before) from the seller and one used book (50.00) from another reader.
     */
    record Order(Person buyer, Person seller, Person owner, long book, long listing, UUID id) {}

    Order order(String gateway) {
        Person seller = seller();
        Person owner = seller();
        Person buyer = buyer();
        long book = book(seller, unique("book"), "100.00", 5);
        long listing = resell(owner, unique("used"), "50.00");
        cartBook(buyer, book, 2);
        cartListing(buyer, listing);
        UUID id = as(buyer, () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka",
                UUID.randomUUID(), null, gateway).orderId());
        run(buyer, () -> payments.pay(buyer.email(), id, gateway, UUID.randomUUID().toString(), null));
        return new Order(buyer, seller, owner, book, listing, id);
    }

    void move(Order o, Person who, OrderTracking.Status... steps) {
        for (OrderTracking.Status step : steps) {
            run(who, () -> shipments.advance(who.email(), o.id(), step));
        }
    }

    void ship(Order o, Person who) {
        move(o, who, OrderTracking.Status.PROCESSING, OrderTracking.Status.SHIPPED);
    }

    void deliver(Order o, Person admin, Person seller) {
        run(admin, () -> shipments.adminAdvance(o.id(), seller.id(), OrderTracking.Status.DELIVERED));
    }

    String orderStatus(Order o) {
        return text("SELECT status FROM purchase_order WHERE id=?", o.id());
    }

    String shipmentStatus(Order o, Person seller) {
        return text("SELECT status FROM seller_shipment WHERE order_id=? AND seller_id=?", o.id(), seller.id());
    }

    String payment(Order o, String column) {
        return text("SELECT " + column + "::text FROM payment_payments WHERE order_id=?", o.id());
    }

    String listingStatus(Order o) {
        return text("SELECT status FROM marketplace_resell_listings WHERE id=?", o.listing());
    }

    int refundRows(Order o) {
        return jdbc.queryForObject("SELECT COUNT(*)::integer FROM payment_refunds WHERE order_id=?", Integer.class, o.id());
    }

    boolean commissionReversed(Order o) {
        return jdbc.queryForObject("SELECT commission_reversed_at IS NOT NULL FROM order_item WHERE order_id=? AND listing_id=?",
                Boolean.class, o.id(), o.listing());
    }

    int bookVersion(Order o) {
        return jdbc.queryForObject("SELECT version::integer FROM book WHERE id=?", Integer.class, o.book());
    }

    List<String> notificationTypes(Person person) {
        assertTrue(dispatcher.awaitIdle(Duration.ofSeconds(20)), "notification worker did not become idle");
        return jdbc.queryForList("SELECT type FROM notification_notifications WHERE user_id=? ORDER BY id",
                String.class, person.id());
    }

    void assertRefused(Person who, Runnable action, String because) {
        var refused = org.junit.jupiter.api.Assertions.assertThrows(ResponseStatusException.class, () -> run(who, action));
        assertTrue(refused.getReason().contains(because), refused.getReason());
    }

    /**
     * Runs the actions at the same moment, each as its person. Returns null for a success and the status code for a
     * ResponseStatusException; anything else, a deadlock for example, fails the test.
     */
    static List<Integer> together(List<Person> people, List<Runnable> actions) throws Exception {
        assertEquals(people.size(), actions.size());
        ExecutorService pool = Executors.newFixedThreadPool(actions.size());
        try {
            CountDownLatch ready = new CountDownLatch(actions.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < actions.size(); i++) {
                Person person = people.get(i);
                Runnable action = actions.get(i);
                Callable<Integer> task = () -> {
                    ready.countDown();
                    go.await();
                    try {
                        run(person, action);
                        return null;
                    } catch (ResponseStatusException e) {
                        return e.getStatusCode().value();
                    }
                };
                futures.add(pool.submit(task));
            }
            assertTrue(ready.await(30, TimeUnit.SECONDS));
            go.countDown();
            List<Integer> results = new ArrayList<>();
            for (Future<Integer> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
