package com.example.EPustok.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.EPustok.market.MarketService;
import com.example.EPustok.order.CheckoutService;
import com.example.EPustok.order.OrderPlacedEvent;
import com.example.EPustok.order.OrderTracking;
import com.example.EPustok.order.ShipmentService;
import com.example.EPustok.payment.PaymentCompletedEvent;
import com.example.EPustok.payment.PaymentService;
import com.example.EPustok.support.TestListing;
import com.example.EPustok.support.WebIT;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Notifications end to end on real PostgreSQL: committed events, idempotency, rollback, ownership and failures. */
@TestPropertySource(properties = {"payment.mock-enabled=true", "payment.bkash-enabled=true"})
class NotificationIT extends WebIT {

    @Autowired CheckoutService checkout;
    @Autowired PaymentService payments;
    @Autowired ShipmentService shipments;
    @Autowired OrderTracking tracking;
    @Autowired MarketService market;
    @Autowired NotificationService notifications;
    @Autowired NotificationDispatcher dispatcher;
    @Autowired ApplicationEventPublisher events;
    @Autowired PlatformTransactionManager transactions;

    private record Cart(Person buyer, Person seller, Person owner, long book) {}

    /** A buyer with one new book and one used book, from two sellers. */
    private Cart cart() {
        Person seller = seller();
        Person owner = buyer();
        Person buyer = buyer();
        long book = book(seller, unique("book"), "100.00", 5);
        cartBook(buyer, book, 2);
        cartListing(buyer, TestListing.builder().ownerId(owner.id()).title(unique("used")).build().insert(jdbc));
        return new Cart(buyer, seller, owner, book);
    }

    private UUID place(Person buyer, UUID requestId, String method) {
        return as(buyer, () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka", requestId, null, method)
                .orderId());
    }

    private void settle() {
        assertTrue(dispatcher.awaitIdle(Duration.ofSeconds(10)), "notification worker did not become idle");
    }

    private List<String> types(Person person) {
        return jdbc.queryForList("SELECT type FROM notification_notifications WHERE user_id=? ORDER BY id",
                String.class, person.id());
    }

    private long notification(Person owner, String reference) {
        return jdbc.queryForObject(
                "INSERT INTO notification_notifications(user_id,type,reference,title,message) VALUES (?,'ORDER_PLACED',?,?,'Body') RETURNING id",
                Long.class, owner.id(), reference, "Title " + reference);
    }

    private boolean unread(long id) {
        return jdbc.queryForObject("SELECT read_at IS NULL FROM notification_notifications WHERE id=?", Boolean.class, id);
    }

    @Test void checkoutAndPaymentNotifyBuyerAndSellersOnceEvenWhenReplayed() {
        Cart c = cart();
        UUID request = UUID.randomUUID();

        UUID order = place(c.buyer(), request, "MOCK");
        assertEquals(order, place(c.buyer(), request, "MOCK"));
        settle();
        assertEquals(List.of("ORDER_PLACED"), types(c.buyer()));
        assertEquals(List.of("SALE_RECEIVED"), types(c.seller()));
        assertEquals(List.of("SALE_RECEIVED"), types(c.owner()));
        assertEquals("Your order " + order.toString().substring(0, 8) + " was placed. Total BDT 300.00.",
                text("SELECT message FROM notification_notifications WHERE user_id=?", c.buyer().id()));

        String key = UUID.randomUUID().toString();
        run(c.buyer(), () -> payments.pay(c.buyer().email(), order, "MOCK", key, null));
        run(c.buyer(), () -> payments.pay(c.buyer().email(), order, "MOCK", key, null));
        settle();
        assertEquals(List.of("ORDER_PLACED", "PAYMENT_COMPLETED"), types(c.buyer()));
        assertEquals(List.of("SALE_RECEIVED", "SALE_PAID"), types(c.seller()));

        // Even a redelivered event adds nothing: the unique key is the last line of defence.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            events.publishEvent(new OrderPlacedEvent(order));
            events.publishEvent(new PaymentCompletedEvent(order));
        });
        settle();
        assertEquals(2, types(c.buyer()).size());
        assertEquals(2, types(c.owner()).size());
    }

    @Test void rolledBackCheckoutCreatesNoNotification() {
        Cart c = cart();

        // The whole order is written and OrderPlacedEvent is published, then the surrounding transaction rolls back.
        UUID order = new TransactionTemplate(transactions).execute(tx -> {
            UUID id = place(c.buyer(), UUID.randomUUID(), "COD");
            tx.setRollbackOnly();
            return id;
        });
        // A checkout that fails itself (no stock left) notifies nobody either.
        jdbc.update("UPDATE book SET stock=0 WHERE id=?", c.book());
        assertThrows(ResponseStatusException.class, () -> place(c.buyer(), UUID.randomUUID(), "COD"));
        settle();

        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order WHERE id=?", Integer.class, order));
        assertEquals(List.of(), types(c.buyer()));
        assertEquals(List.of(), types(c.seller()));
        assertEquals(List.of(), types(c.owner()));
    }

    private long attempt(UUID order) {
        return jdbc.queryForObject("SELECT version FROM payment_payments WHERE order_id=?", Long.class, order);
    }

    @Test void adminConfirmationNotifiesPaymentCompletedButAFailedPaymentDoesNot() {
        Cart c = cart();
        Person admin = admin();
        UUID order = place(c.buyer(), UUID.randomUUID(), "BKASH");
        run(c.buyer(), () -> payments.pay(c.buyer().email(), order, "BKASH", UUID.randomUUID().toString(), null));
        run(admin, () -> payments.fail(order, attempt(order)));
        settle();
        assertEquals(List.of("ORDER_PLACED"), types(c.buyer()));

        run(c.buyer(), () -> payments.pay(c.buyer().email(), order, "BKASH", UUID.randomUUID().toString(), null));
        run(admin, () -> payments.confirm(order, attempt(order)));
        assertThrows(ResponseStatusException.class, () -> run(admin, () -> payments.confirm(order, attempt(order))));
        settle();
        assertEquals(List.of("ORDER_PLACED", "PAYMENT_COMPLETED"), types(c.buyer()));
    }

    @Test void cashOnDeliveryNotifiesPaymentCompletedOnlyAtTheLastDelivery() {
        Cart c = cart();
        Person admin = admin();
        UUID order = place(c.buyer(), UUID.randomUUID(), "COD");
        run(c.buyer(), () -> payments.pay(c.buyer().email(), order, "COD", UUID.randomUUID().toString(), null));
        run(admin, () -> tracking.advance(order, OrderTracking.Status.PROCESSING));
        run(admin, () -> tracking.advance(order, OrderTracking.Status.SHIPPED));
        run(admin, () -> shipments.adminAdvance(order, c.seller().id(), OrderTracking.Status.DELIVERED));
        settle();
        assertEquals(List.of("ORDER_PLACED"), types(c.buyer()));

        run(admin, () -> shipments.adminAdvance(order, c.owner().id(), OrderTracking.Status.DELIVERED));
        settle();
        assertEquals(List.of("ORDER_PLACED", "PAYMENT_COMPLETED"), types(c.buyer()));
        assertEquals(List.of("SALE_RECEIVED", "SALE_PAID"), types(c.owner()));
    }

    @Test void acceptedExchangeOfferNotifiesTheOffererOnly() {
        Person owner = buyer();
        Person offerer = buyer();
        Person other = buyer();
        long listing = exchange(owner, unique("swap"));
        long offer = as(offerer, () -> market.makeExchangeOffer(offerer.email(), listing, "Offered", "Author").getId());
        run(other, () -> market.makeExchangeOffer(other.email(), listing, "Other", "Author"));

        run(owner, () -> market.acceptExchangeOffer(owner.email(), offer));
        assertThrows(ResponseStatusException.class, () -> run(owner, () -> market.acceptExchangeOffer(owner.email(), offer)));
        settle();

        assertEquals(List.of("EXCHANGE_ACCEPTED"), types(offerer));
        assertEquals(List.of(), types(owner));
        assertEquals(List.of(), types(other));
    }

    @Test void aNotificationThatCannotBeSavedDoesNotFailCheckout() throws Exception {
        Cart c = cart();
        String name = "reject_notification_" + c.buyer().id();
        jdbc.execute("CREATE FUNCTION " + name + "() RETURNS trigger AS $$ BEGIN IF NEW.user_id = " + c.buyer().id()
                + " THEN RAISE EXCEPTION 'forced failure'; END IF; RETURN NEW; END $$ LANGUAGE plpgsql");
        jdbc.execute("CREATE TRIGGER " + name + " BEFORE INSERT ON notification_notifications FOR EACH ROW EXECUTE FUNCTION " + name + "()");
        try {
            var response = mvc.perform(form(c.buyer(), "/buyer/checkout").param("name", "Recipient")
                            .param("phone", "01234567890").param("address", "Dhaka")
                            .param("requestId", UUID.randomUUID().toString()).param("gateway", "MOCK"))
                    .andExpect(status().is3xxRedirection()).andReturn().getResponse();
            settle();

            assertTrue(response.getRedirectedUrl().startsWith("/buyer/orders/"));
            assertEquals("PROCESSING", text("SELECT status FROM purchase_order WHERE buyer_id=?", c.buyer().id()));
            assertEquals("COMPLETED", text("SELECT p.status FROM payment_payments p JOIN purchase_order o ON o.id=p.order_id WHERE o.buyer_id=?", c.buyer().id()));
            assertEquals(List.of(), types(c.buyer()));
        } finally {
            jdbc.execute("DROP TRIGGER " + name + " ON notification_notifications");
            jdbc.execute("DROP FUNCTION " + name + "()");
        }
    }

    @Test void aUserCannotReadOrMarkAnotherUsersNotification() throws Exception {
        Person owner = buyer();
        Person intruder = buyer();
        Person admin = admin();
        String secret = unique("private");
        long id = notification(owner, secret);

        for (Person person : new Person[] {intruder, admin}) {
            assertFalse(page(person, "/notifications").contains(secret));
            mvc.perform(get("/api/notifications").with(signedIn(person)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalItems").value(0))
                    .andExpect(jsonPath("$.items").isEmpty());
            mvc.perform(post("/api/notifications/{id}/read", id).with(signedIn(person)).with(csrf()))
                    .andExpect(status().isNotFound());
            mvc.perform(form(person, "/notifications/{id}/read", id)).andExpect(status().isNotFound());
            mvc.perform(form(person, "/notifications/read-all")).andExpect(status().is3xxRedirection());
            mvc.perform(post("/api/notifications/read-all").with(signedIn(person)).with(csrf()))
                    .andExpect(jsonPath("$.updated").value(0));
        }
        // A user id in the request is ignored: the owner always comes from the login.
        mvc.perform(get("/api/notifications").param("userId", Long.toString(owner.id())).with(signedIn(intruder)))
                .andExpect(jsonPath("$.totalItems").value(0));
        assertTrue(unread(id));
    }

    @Test void anonymousCallersAreRefusedAndPostsNeedACsrfToken() throws Exception {
        Person owner = buyer();
        long id = notification(owner, unique("n"));

        mvc.perform(get("/notifications")).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/signin"));
        mvc.perform(get("/api/notifications")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/notifications/{id}/read", id).with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/notifications/{id}/read", id).with(signedIn(owner))).andExpect(status().isForbidden());
        mvc.perform(post("/notifications/{id}/read", id).with(signedIn(owner))).andExpect(status().isForbidden());
        assertTrue(unread(id));
    }

    @Test void ownerPagesThroughNotificationsAndMarksThemRead() throws Exception {
        Person owner = buyer();
        long first = notification(owner, "ref-00");
        long second = notification(owner, "ref-01");
        for (int i = 2; i < 23; i++) {
            notification(owner, "ref-%02d".formatted(i));
        }

        String html = page(owner, "/notifications");
        assertTrue(html.contains("Notifications (23)"), "nav shows the unread count");
        assertTrue(html.contains("Title ref-22"));
        assertFalse(html.contains("Title ref-00"));
        assertTrue(html.contains("/notifications?page=1"));
        assertTrue(page(owner, "/notifications?page=1").contains("Title ref-00"));
        assertTrue(page(owner, "/").contains("Notifications (23)"));

        mvc.perform(get("/api/notifications").param("page", "1").with(signedIn(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.totalItems").value(23))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[2].link").value("/buyer/orders/ref-00"))
                .andExpect(jsonPath("$.items[2].read").value(false));
        mvc.perform(get("/api/notifications").param("page", "-1").with(signedIn(owner))).andExpect(status().isBadRequest());

        mvc.perform(form(owner, "/notifications/{id}/read", first).param("page", "1"))
                .andExpect(redirectedUrl("/notifications?page=1"));
        mvc.perform(post("/api/notifications/{id}/read", second).with(signedIn(owner)).with(csrf()))
                .andExpect(status().isNoContent());
        assertFalse(unread(first));
        assertEquals(21, as(owner, () -> notifications.unreadCount(owner.email())));

        mvc.perform(post("/api/notifications/read-all").with(signedIn(owner)).with(csrf()))
                .andExpect(jsonPath("$.updated").value(21));
        String read = page(owner, "/notifications");
        assertFalse(read.contains("Mark all as read"));
        assertFalse(read.contains("Notifications (23)"));
    }
}
