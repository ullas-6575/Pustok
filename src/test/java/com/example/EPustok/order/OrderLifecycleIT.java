package com.example.EPustok.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.EPustok.payment.PaymentService;
import com.example.EPustok.support.WebIT;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;

/** Payment settlement, cancellation, expiry and shipment states on real PostgreSQL, with the demo gateways on. */
@TestPropertySource(properties = {"payment.mock-enabled=true", "payment.bkash-enabled=true", "payment.nagad-enabled=true"})
class OrderLifecycleIT extends WebIT {

    @Autowired CheckoutService checkout;
    @Autowired PaymentService payments;
    @Autowired OrderTracking tracking;
    @Autowired ShipmentService shipments;
    @Autowired UnpaidOrderExpiry expiry;

    /** One new book (stock 5, two ordered) and one used book, paid with the given gateway. */
    private record Order(Person buyer, Person seller, Person owner, long book, long listing, UUID id) {}

    private Order order(String gateway) {
        Person seller = seller();
        Person owner = seller();
        Person buyer = buyer();
        long book = book(seller, unique("book"), "100.00", 5);
        long listing = resell(owner, unique("used"), "50.00");
        cartBook(buyer, book, 2);
        cartListing(buyer, listing);
        UUID id = as(buyer, () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka",
                UUID.randomUUID(), null, gateway == null ? "COD" : gateway).orderId());
        if (gateway != null) {
            run(buyer, () -> payments.pay(buyer.email(), id, gateway, UUID.randomUUID().toString(), null));
        }
        return new Order(buyer, seller, owner, book, listing, id);
    }

    private String orderStatus(UUID id) {
        return text("SELECT status FROM purchase_order WHERE id=?", id);
    }

    private String paymentStatus(UUID id) {
        return text("SELECT status FROM payment_payments WHERE order_id=?", id);
    }

    private String attempt(UUID id) {
        return text("SELECT version::text FROM payment_payments WHERE order_id=?", id);
    }

    /** As if the latest payment attempt, and the order itself, were this old. */
    private void age(UUID id, int hours) {
        jdbc.update("UPDATE purchase_order SET created_at=now() - ? * INTERVAL '1 hour', "
                + "payment_window_started_at=now() - ? * INTERVAL '1 hour' WHERE id=?", hours, hours, id);
    }

    private void assertRestored(Order o) {
        assertEquals("CANCELLED", orderStatus(o.id()));
        assertEquals(5, stock(o.book()));
        assertEquals("AVAILABLE", text("SELECT status FROM marketplace_resell_listings WHERE id=?", o.listing()));
    }

    @Test void adminConfirmsOrFailsPendingPaymentAndAFailedOneCanBeRetried() throws Exception {
        Order o = order("BKASH");
        Person admin = admin();
        String adminPage = page(admin, "/admin/orders/" + o.id());
        assertTrue(adminPage.contains("Payment state: PENDING"));
        assertTrue(adminPage.contains("/payment/confirm"));
        assertTrue(adminPage.contains("/payment/fail"));
        assertTrue(adminPage.contains("name=\"attempt\" value=\"" + attempt(o.id()) + "\""));
        String first = attempt(o.id());
        // Unpaid online orders cannot move, so no status button is offered.
        assertFalse(adminPage.contains("/status\""));
        assertTrue(page(admin, "/admin/orders").contains("Payment: pending"));

        assertEquals(302, mvc.perform(form(admin, "/admin/orders/{id}/payment/fail", o.id()).param("attempt", first))
                .andReturn().getResponse().getStatus());
        assertEquals("FAILED", paymentStatus(o.id()));
        assertEquals("PLACED", orderStatus(o.id()));
        String buyerPage = page(o.buyer(), "/buyer/orders/" + o.id());
        assertTrue(buyerPage.contains("Retry payment"));
        assertTrue(buyerPage.contains("value=\"NAGAD\""));

        run(o.buyer(), () -> payments.pay(o.buyer().email(), o.id(), "NAGAD", UUID.randomUUID().toString(), null));
        assertEquals("NAGAD", text("SELECT payment_method FROM purchase_order WHERE id=?", o.id()));
        // A page still showing the first attempt cannot settle the retry.
        var stale = mvc.perform(form(admin, "/admin/orders/{id}/payment/confirm", o.id()).param("attempt", first))
                .andReturn();
        assertTrue(String.valueOf(stale.getFlashMap().get("message")).contains("changed since you opened"));
        assertEquals("PENDING", paymentStatus(o.id()));
        assertEquals("PLACED", orderStatus(o.id()));
        mvc.perform(form(admin, "/admin/orders/{id}/payment/confirm", o.id()).param("attempt", attempt(o.id())));
        assertEquals("COMPLETED", paymentStatus(o.id()));
        assertEquals("PROCESSING", orderStatus(o.id()));

        String paid = page(o.buyer(), "/buyer/orders/" + o.id());
        assertTrue(paid.contains("Only an admin can cancel it with a refund"));
        assertFalse(paid.contains("/cancel"));
        assertThrows(ResponseStatusException.class, () -> run(admin, () -> tracking.cancelUnpaid(o.id())));
        assertThrows(ResponseStatusException.class, () -> run(o.buyer(), () -> tracking.cancel(o.buyer().email(), o.id())));
    }

    @Test void buyersCannotSettlePayments() throws Exception {
        Order o = order("BKASH");
        assertThrows(AccessDeniedException.class, () -> run(o.buyer(), () -> payments.confirm(o.id(), 0)));
        assertEquals(403, mvc.perform(form(o.buyer(), "/admin/orders/{id}/payment/confirm", o.id()).param("attempt", "0"))
                .andReturn().getResponse().getStatus());
        assertEquals("PENDING", paymentStatus(o.id()));
    }

    /**
     * A paid online order shows PROCESSING while its shipments are still PLACED. The admin page must offer the step
     * the shipments can take, and each offered step must work.
     */
    @Test void offeredStatusFollowsTheShipmentsOfAPaidOrder() throws Exception {
        Order o = order("MOCK");
        Person admin = admin();
        assertEquals("PROCESSING", orderStatus(o.id()));
        for (String next : new String[] {"PROCESSING", "SHIPPED", "DELIVERED"}) {
            String html = page(admin, "/admin/orders/" + o.id());
            assertTrue(html.contains("<option value=\"" + next + "\""), "offers " + next);
            run(admin, () -> tracking.advance(o.id(), OrderTracking.Status.valueOf(next)));
        }
        assertEquals("DELIVERED", orderStatus(o.id()));
        assertFalse(page(admin, "/admin/orders/" + o.id()).contains("name=\"status\""));
    }

    @Test void cashOnDeliveryPaymentCompletesWhenTheLastShipmentIsDelivered() {
        Order o = order("COD");
        Person admin = admin();
        for (Person from : new Person[] {o.seller(), o.owner()}) {
            run(from, () -> shipments.advance(from.email(), o.id(), OrderTracking.Status.PROCESSING));
            run(from, () -> shipments.advance(from.email(), o.id(), OrderTracking.Status.SHIPPED));
        }
        run(admin, () -> shipments.adminAdvance(o.id(), o.seller().id(), OrderTracking.Status.DELIVERED));
        assertEquals("PENDING", paymentStatus(o.id()));
        run(admin, () -> shipments.adminAdvance(o.id(), o.owner().id(), OrderTracking.Status.DELIVERED));
        assertEquals("DELIVERED", orderStatus(o.id()));
        assertEquals("COMPLETED", paymentStatus(o.id()));
    }

    @Test void cancelButtonDisappearsOnceAnySellerStarts() throws Exception {
        Order o = order("COD");
        assertTrue(page(o.buyer(), "/buyer/orders/" + o.id()).contains("Cancel order"));
        run(o.seller(), () -> shipments.advance(o.seller().email(), o.id(), OrderTracking.Status.PROCESSING));
        // The order status is still PLACED (the other shipment has not started), but cancelling would fail.
        assertEquals("PLACED", orderStatus(o.id()));
        assertFalse(page(o.buyer(), "/buyer/orders/" + o.id()).contains("Cancel order"));
        assertThrows(ResponseStatusException.class, () -> run(o.buyer(), () -> tracking.cancel(o.buyer().email(), o.id())));
        // Mixed shipments: no whole-order step is offered, each shipment has its own.
        String html = page(admin(), "/admin/orders/" + o.id());
        assertFalse(html.contains("Next status"));
        assertTrue(html.contains("Update shipment status"));
    }

    @Test void adminCancelsAnUnpaidOrderRestoringStockAndListing() throws Exception {
        Order o = order("BKASH");
        Person admin = admin();
        int version = jdbc.queryForObject("SELECT version FROM book WHERE id=?", Integer.class, o.book());
        assertTrue(page(admin, "/admin/orders/" + o.id()).contains("Cancel unpaid order"));

        mvc.perform(form(admin, "/admin/orders/{id}/cancel", o.id()));

        assertRestored(o);
        assertEquals("FAILED", paymentStatus(o.id()));
        assertEquals(version + 1, jdbc.queryForObject("SELECT version FROM book WHERE id=?", Integer.class, o.book()));
        assertThrows(ResponseStatusException.class, () -> run(admin, () -> tracking.cancelUnpaid(o.id())));
        assertEquals(5, stock(o.book()));
    }

    @Test void shippedCashOrderCannotBeCancelled() {
        Order o = order("COD");
        Person admin = admin();
        run(admin, () -> tracking.advance(o.id(), OrderTracking.Status.PROCESSING));
        run(admin, () -> tracking.advance(o.id(), OrderTracking.Status.SHIPPED));
        assertThrows(ResponseStatusException.class, () -> run(admin, () -> tracking.cancelUnpaid(o.id())));
        assertEquals(3, stock(o.book()));
    }

    @Test void onlyOverdueUnpaidOnlineOrdersExpire() {
        Order pending = order("BKASH");
        Order noPaymentRow = order(null);
        jdbc.update("UPDATE purchase_order SET payment_method='NAGAD' WHERE id=?", noPaymentRow.id());
        Order cash = order("COD");
        Order paid = order("MOCK");
        Order fresh = order("BKASH");
        for (Order o : new Order[] {pending, noPaymentRow, cash, paid}) {
            age(o.id(), 25);
        }

        expiry.expireOverdue();

        assertRestored(pending);
        assertEquals("FAILED", paymentStatus(pending.id()));
        assertRestored(noPaymentRow);
        assertEquals("PLACED", orderStatus(cash.id()));
        assertEquals("PROCESSING", orderStatus(paid.id()));
        assertEquals("PLACED", orderStatus(fresh.id()));
        expiry.expireOverdue();
        assertEquals(5, stock(pending.book()));
    }

    @Test void anOldOrderWhoseWindowStartedRecentlyIsKept() {
        // What V20 leaves behind for an order placed long before the upgrade.
        Order legacy = order("NAGAD");
        jdbc.update("UPDATE purchase_order SET created_at=now() - INTERVAL '90 days' WHERE id=?", legacy.id());

        expiry.expireOverdue();

        assertEquals("PLACED", orderStatus(legacy.id()));
        assertEquals("PENDING", paymentStatus(legacy.id()));
    }

    @Test void aRetryRestartsTheExpiryWindowAndAReplayedRequestDoesNot() {
        Order o = order("BKASH");
        Person admin = admin();
        run(admin, () -> payments.fail(o.id(), Long.parseLong(attempt(o.id()))));
        age(o.id(), 25);
        String key = UUID.randomUUID().toString();

        run(o.buyer(), () -> payments.pay(o.buyer().email(), o.id(), "BKASH", key, null));
        expiry.expireOverdue();
        assertEquals("PLACED", orderStatus(o.id()), "a late retry gets a full window");

        age(o.id(), 25);
        run(o.buyer(), () -> payments.pay(o.buyer().email(), o.id(), "BKASH", key, null));
        expiry.expireOverdue();
        assertRestored(o);
    }
}
