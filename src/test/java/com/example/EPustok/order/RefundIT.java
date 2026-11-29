package com.example.EPustok.order;

import static com.example.EPustok.order.OrderTracking.Status.DELIVERY_FAILED;
import static com.example.EPustok.order.OrderTracking.Status.PROCESSING;
import static com.example.EPustok.order.OrderTracking.Status.RETURNED;
import static com.example.EPustok.order.OrderTracking.Status.SHIPPED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

/** Admin refunds on real PostgreSQL: money, stock, listings, commission, audit, repeats and races. */
class RefundIT extends FulfilmentIT {

    private String flash(Person who, String url, String reason, Object... vars) throws Exception {
        return String.valueOf(mvc.perform(form(who, url, vars).param("reason", reason)).andReturn().getFlashMap()
                .get("message"));
    }

    @Test void aPaidUnshippedOrderIsCancelledWithOneRefundPerShipment() throws Exception {
        Order o = order("MOCK");
        Person admin = admin();
        move(o, o.seller(), PROCESSING);
        assertEquals(3, stock(o.book()));
        assertRefused(o.buyer(), () -> tracking.cancel(o.buyer().email(), o.id()), "Ask an admin");
        assertRefused(admin, () -> tracking.cancelUnpaid(o.id()), "Cancel and refund");
        assertTrue(page(admin, "/admin/orders/" + o.id()).contains("Cancel and refund order"));

        String message = flash(admin, "/admin/orders/{id}/refund", "Ordered by mistake", o.id());

        assertTrue(message.contains("Refund of BDT 250.00 recorded"), message);
        assertEquals("CANCELLED", orderStatus(o));
        assertEquals("CANCELLED", shipmentStatus(o, o.seller()));
        assertEquals("CANCELLED", shipmentStatus(o, o.owner()));
        assertEquals("REFUNDED", payment(o, "status"));
        assertEquals("250.00", payment(o, "refunded_amount"));
        assertEquals(5, stock(o.book()));
        assertEquals("AVAILABLE", listingStatus(o));
        assertTrue(commissionReversed(o));
        assertEquals("2.50", text("SELECT commission_amount::text FROM order_item WHERE order_id=? AND listing_id=?",
                o.id(), o.listing()), "the snapshot of the sale stays");
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*)::integer FROM payment_refunds WHERE order_id=? AND requested_by=? AND reason='Ordered by mistake' "
                        + "AND created_at IS NOT NULL AND method='GATEWAY' AND gateway_reference LIKE 'MOCK-RF-%'",
                Integer.class, o.id(), admin.id()));

        // A repeat, from the page or the service, changes nothing.
        int version = bookVersion(o);
        String paymentVersion = payment(o, "version");
        assertTrue(flash(admin, "/admin/orders/{id}/refund", "Again", o.id()).startsWith("Already refunded"));
        assertEquals(0, as(admin, () -> refunds.refundShipment(admin.email(), o.id(), o.seller().id(),
                OrderState.PROCESSING, "Again")).shipments());
        assertEquals(2, refundRows(o));
        assertEquals(5, stock(o.book()));
        assertEquals(version, bookVersion(o));
        assertEquals(paymentVersion, payment(o, "version"));

        String adminPage = page(admin, "/admin/orders/" + o.id());
        assertTrue(adminPage.contains("Recorded by " + admin.name()));
        assertTrue(adminPage.contains("Payment: Test card, refunded"));
        assertFalse(adminPage.contains("/refund\""), "nothing left to refund");
        String buyerPage = page(o.buyer(), "/buyer/orders/" + o.id());
        assertTrue(buyerPage.contains("Refunded BDT 200.00"));
        assertTrue(buyerPage.contains("Refunded BDT 50.00"));
        assertTrue(buyerPage.contains("Refund reason: Ordered by mistake"));
        assertTrue(buyerPage.contains("Your payment was refunded"));
        assertFalse(buyerPage.contains("Recorded by"));
        String sales = page(o.owner(), "/seller/orders");
        assertTrue(sales.contains("Refunded to the buyer: BDT 50.00"));
        assertTrue(sales.contains("commission reversed: nothing is due"));
        assertFalse(sales.contains("You receive"));
        assertFalse(sales.contains("Recorded by"));
        assertTrue(page(o.seller(), "/seller/orders").contains("Refunded to the buyer: BDT 200.00"));
        assertEquals(2, Collections.frequency(notificationTypes(o.buyer()), "REFUND_ISSUED"));
        assertEquals(1, Collections.frequency(notificationTypes(o.seller()), "SALE_REFUNDED"));
        assertEquals(1, Collections.frequency(notificationTypes(o.owner()), "SALE_REFUNDED"));

        // The reopened used book can be sold again, and the old order cannot reopen that new sale.
        Person next = buyer();
        cartListing(next, o.listing());
        as(next, () -> checkout.place(next.email(), "Recipient", "01234567890", "Dhaka", UUID.randomUUID()));
        assertEquals(0, as(admin, () -> refunds.cancelAndRefund(admin.email(), o.id(), "Again")).shipments());
        assertEquals("CLOSED", listingStatus(o));
    }

    @Test void shipmentsAreRefundedOneByOneAndGoodsThatLeftAreNotRestocked() throws Exception {
        Order o = order("MOCK");
        Person admin = admin();
        ship(o, o.seller());

        assertRefused(admin, () -> refunds.cancelAndRefund(admin.email(), o.id(), "No"), "already shipped");
        assertRefused(admin, () -> refunds.refundShipment(admin.email(), o.id(), o.seller().id(), OrderState.SHIPPED, "No"),
                "on its way");
        // The page showed the other shipment before it started processing.
        move(o, o.owner(), PROCESSING);
        assertRefused(admin, () -> refunds.refundShipment(admin.email(), o.id(), o.owner().id(), OrderState.PLACED, "No"),
                "changed since you opened");
        assertEquals(0, refundRows(o));
        assertEquals("CLOSED", listingStatus(o));

        String done = flash(admin, "/admin/orders/{id}/shipments/{seller}/refund?seen=PROCESSING", "Out of print",
                o.id(), o.owner().id());

        assertTrue(done.contains("BDT 50.00"), done);
        assertEquals("CANCELLED", shipmentStatus(o, o.owner()));
        assertEquals("AVAILABLE", listingStatus(o));
        assertEquals(3, stock(o.book()), "the other shipment is still on its way");
        assertEquals("COMPLETED", payment(o, "status"));
        assertEquals("50.00", payment(o, "refunded_amount"));
        assertEquals("SHIPPED", orderStatus(o));
        assertTrue(page(o.buyer(), "/buyer/orders/" + o.id()).contains("completed, BDT 50.00 refunded"));
        assertTrue(page(o.buyer(), "/buyer/orders").contains("partly refunded"));

        deliver(o, admin, o.seller());
        assertEquals("DELIVERED", orderStatus(o));
        run(admin, () -> refunds.refundShipment(admin.email(), o.id(), o.seller().id(), OrderState.DELIVERED, "Damaged"));
        assertEquals(3, stock(o.book()), "the buyer keeps delivered books");
        assertEquals("DELIVERED", shipmentStatus(o, o.seller()));
        assertEquals("REFUNDED", payment(o, "status"));
        assertEquals("250.00", payment(o, "refunded_amount"));
        assertEquals("DELIVERED", orderStatus(o));
    }

    @Test void aFailedDeliveryCanBeRefundedBeforeTheParcelReturnsAndStockComesBackOnlyOnReturn() {
        Order o = order("MOCK");
        Person admin = admin();
        ship(o, o.seller());
        move(o, o.seller(), DELIVERY_FAILED);

        run(admin, () -> refunds.refundShipment(admin.email(), o.id(), o.seller().id(), OrderState.DELIVERY_FAILED, "Lost"));
        assertEquals(3, stock(o.book()));
        assertEquals("DELIVERY_FAILED", shipmentStatus(o, o.seller()));
        assertEquals("200.00", payment(o, "refunded_amount"));

        run(admin, () -> shipments.adminAdvance(o.id(), o.seller().id(), RETURNED));
        assertEquals(5, stock(o.book()));
        assertEquals(1, refundRows(o));
    }

    @Test void onlyACompletedPaymentCanBeRefundedAndTheMethodIsHonest() {
        Person admin = admin();
        Order pending = order("BKASH");
        assertRefused(admin, () -> refunds.cancelAndRefund(admin.email(), pending.id(), "No"), "Only a completed payment");

        // Confirmed by hand: the simulated gateway never issued a transaction, so the money goes back by hand.
        run(admin, () -> payments.confirm(pending.id(), Long.parseLong(payment(pending, "version"))));
        var manual = as(admin, () -> refunds.cancelAndRefund(admin.email(), pending.id(), "Closed"));
        assertTrue(manual.manual());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*)::integer FROM payment_refunds WHERE order_id=? "
                + "AND method='MANUAL' AND gateway_reference IS NULL", Integer.class, pending.id()));

        Order cash = order("COD");
        assertRefused(admin, () -> refunds.cancelAndRefund(admin.email(), cash.id(), "No"), "Only a completed payment");
        ship(cash, cash.seller());
        ship(cash, cash.owner());
        deliver(cash, admin, cash.seller());
        run(cash.owner(), () -> shipments.advance(cash.owner().email(), cash.id(), DELIVERY_FAILED));
        assertEquals("200.00", payment(cash, "collected_amount"));
        assertRefused(admin, () -> refunds.refundShipment(admin.email(), cash.id(), cash.owner().id(),
                OrderState.DELIVERY_FAILED, "No"), "No cash was collected");
        assertRefused(admin, () -> refunds.cancelAndRefund(admin.email(), cash.id(), "No"), "one by one");
        var refunded = as(admin, () -> refunds.refundShipment(admin.email(), cash.id(), cash.seller().id(),
                OrderState.DELIVERED, "Wrong edition"));
        assertTrue(refunded.manual());
        assertEquals("REFUNDED", payment(cash, "status"), "everything collected is back");
        assertEquals("200.00", payment(cash, "refunded_amount"));
        assertNull(jdbc.queryForObject("SELECT gateway_reference FROM payment_refunds WHERE order_id=?", String.class, cash.id()));
    }

    @Test void onlyAdminsRefundAndAReasonIsRequired() throws Exception {
        Order o = order("MOCK");
        Person admin = admin();
        for (Person other : new Person[] {o.buyer(), o.seller()}) {
            assertThrows(AccessDeniedException.class,
                    () -> run(other, () -> refunds.cancelAndRefund(other.email(), o.id(), "Mine")));
            assertThrows(AccessDeniedException.class, () -> run(other,
                    () -> payments.refund(o.id(), o.seller().id(), java.math.BigDecimal.TEN, "Mine", other.id())));
            assertEquals(403, mvc.perform(form(other, "/admin/orders/{id}/refund", o.id()).param("reason", "Mine"))
                    .andReturn().getResponse().getStatus());
        }
        assertTrue(flash(admin, "/admin/orders/{id}/refund", "   ", o.id()).contains("Enter the reason"));
        assertTrue(flash(admin, "/admin/orders/{id}/refund", "x".repeat(501), o.id()).contains("at most 500"));
        assertEquals(404, mvc.perform(form(admin, "/admin/orders/{id}/shipments/{seller}/refund", o.id(), o.buyer().id())
                .param("seen", "PLACED").param("reason", "No")).andReturn().getResponse().getStatus());
        assertEquals(0, refundRows(o));
        assertEquals("COMPLETED", payment(o, "status"));
    }

    @Test void theDatabaseRefusesASecondRefundAndAnOversizedOne() {
        Order o = order("MOCK");
        Person admin = admin();
        run(admin, () -> refunds.cancelAndRefund(admin.email(), o.id(), "Once"));

        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> jdbc.update(
                "INSERT INTO payment_refunds(order_id,seller_id,amount,gateway,method,reason,requested_by) VALUES (?,?,1,'MOCK','MANUAL','twice',?)",
                o.id(), o.seller().id(), admin.id()));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE payment_payments SET refunded_amount=amount+1 WHERE order_id=?", o.id()));
    }

    @Test void simultaneousRefundsPayOnceAndRestockOnce() throws Exception {
        Person admin = admin();
        for (int round = 0; round < 5; round++) {
            Order o = order("MOCK");
            List<Person> people = new ArrayList<>();
            List<Runnable> actions = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                people.add(admin);
                actions.add(i % 2 == 0
                        ? () -> refunds.cancelAndRefund(admin.email(), o.id(), "Race")
                        : () -> refunds.refundShipment(admin.email(), o.id(), o.seller().id(), OrderState.PLACED, "Race"));
            }

            for (Integer status : together(people, actions)) {
                assertNull(status, "a repeat is a quiet no-op, never an error");
            }

            assertEquals(2, refundRows(o));
            assertEquals(5, stock(o.book()));
            assertEquals("250.00", payment(o, "refunded_amount"));
            assertEquals("REFUNDED", payment(o, "status"));
        }
    }

    /** Either the parcel leaves and the whole-order refund is refused, or the refund wins and nothing leaves. */
    @Test void aRefundRacingAShipmentLeavesOneConsistentOutcome() throws Exception {
        Person admin = admin();
        for (int round = 0; round < 12; round++) {
            Order o = order("MOCK");
            move(o, o.seller(), PROCESSING);

            List<Integer> results = together(List.of(admin, o.seller()), List.of(
                    () -> refunds.cancelAndRefund(admin.email(), o.id(), "Race"),
                    () -> shipments.advance(o.seller().email(), o.id(), SHIPPED)));

            if ("SHIPPED".equals(shipmentStatus(o, o.seller()))) {
                assertEquals(409, results.get(0));
                assertNull(results.get(1));
                assertEquals(0, refundRows(o));
                assertEquals(3, stock(o.book()));
                assertEquals("COMPLETED", payment(o, "status"));
            } else {
                assertNull(results.get(0));
                assertEquals(409, results.get(1));
                assertEquals(2, refundRows(o));
                assertEquals(5, stock(o.book()));
                assertEquals("CANCELLED", orderStatus(o));
            }
        }
    }
}
