package com.example.EPustok.order;

import static com.example.EPustok.order.OrderTracking.Status.DELIVERED;
import static com.example.EPustok.order.OrderTracking.Status.DELIVERY_FAILED;
import static com.example.EPustok.order.OrderTracking.Status.PROCESSING;
import static com.example.EPustok.order.OrderTracking.Status.RETURNED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Failed deliveries and returned parcels on real PostgreSQL: per shipment, once, with the cash payment. */
class ReturnIT extends FulfilmentIT {

    private String post(Person who, String url, String status, String reason, Object... vars) throws Exception {
        return String.valueOf(mvc.perform(form(who, url, vars).param("status", status).param("reason", reason))
                .andReturn().getFlashMap().get("message"));
    }

    @Test void aCashParcelThatFailsAndReturnsIsRestockedOnceAndOnlyDeliveredBooksArePaid() throws Exception {
        Order o = order("COD");
        Person admin = admin();
        ship(o, o.seller());
        ship(o, o.owner());
        assertTrue(page(o.seller(), "/seller/orders").contains("Report delivery failed"));

        post(o.seller(), "/seller/orders/{id}/status", "DELIVERY_FAILED", "Nobody home", o.id());

        assertEquals("DELIVERY_FAILED", shipmentStatus(o, o.seller()));
        assertEquals("SHIPPED", orderStatus(o), "the other parcel is still on its way");
        assertEquals("PENDING", payment(o, "status"));
        assertEquals(3, stock(o.book()), "nothing returns before the parcel does");
        assertEquals("Nobody home", text("SELECT delivery_failure_reason FROM seller_shipment WHERE order_id=? AND seller_id=? "
                + "AND delivery_failed_at IS NOT NULL AND delivery_failed_by=seller_id", o.id(), o.seller().id()));

        deliver(o, admin, o.owner());
        assertEquals("DELIVERY_FAILED", orderStatus(o));
        assertEquals("COMPLETED", payment(o, "status"));
        assertEquals("50.00", payment(o, "collected_amount"));
        assertTrue(page(o.buyer(), "/buyer/orders/" + o.id()).contains("collected BDT 50.00"));
        assertTrue(notificationTypes(o.buyer()).containsAll(List.of("DELIVERY_FAILED", "PAYMENT_COMPLETED")));
        assertEquals("Payment of BDT 50.00", text("SELECT left(message,20) FROM notification_notifications "
                + "WHERE user_id=? AND type='PAYMENT_COMPLETED'", o.buyer().id()));
        assertFalse(notificationTypes(o.seller()).contains("SALE_PAID"), "nothing was paid for the failed parcel");
        // Only an admin confirms the return: a seller cannot restock the books or reopen a used-book listing alone.
        assertFalse(page(o.seller(), "/seller/orders").contains("value=\"RETURNED\""));
        assertEquals("Sellers cannot set this status", post(o.seller(), "/seller/orders/{id}/status", "RETURNED", "", o.id()));
        assertEquals("DELIVERY_FAILED", shipmentStatus(o, o.seller()));
        assertEquals(3, stock(o.book()));
        assertFalse(commissionReversed(o));
        post(admin, "/admin/orders/{id}/shipments/{seller}/status", "RETURNED", "", o.id(), o.seller().id());

        assertEquals("RETURNED", shipmentStatus(o, o.seller()));
        assertEquals("DELIVERED", orderStatus(o));
        assertEquals(5, stock(o.book()));
        assertEquals("CLOSED", listingStatus(o), "the delivered used book stays sold");
        assertFalse(commissionReversed(o));
        assertEquals("1", text("SELECT COUNT(*)::text FROM seller_shipment WHERE order_id=? AND returned_at IS NOT NULL "
                + "AND returned_by=?", o.id(), admin.id()));
        int version = bookVersion(o);
        post(o.seller(), "/seller/orders/{id}/status", "RETURNED", "", o.id());
        assertRefused(admin, () -> shipments.adminAdvance(o.id(), o.seller().id(), RETURNED), "transition is invalid");
        assertEquals(5, stock(o.book()));
        assertEquals(version, bookVersion(o));
        assertEquals("50.00", payment(o, "collected_amount"));
        assertTrue(page(o.seller(), "/seller/orders").contains("The books are back in stock."));
        assertTrue(page(o.buyer(), "/buyer/orders/" + o.id()).contains("Returned to the seller on"));
        assertTrue(notificationTypes(o.buyer()).contains("SHIPMENT_RETURNED"));
        assertTrue(notificationTypes(o.seller()).containsAll(List.of("SALE_DELIVERY_FAILED", "SALE_RETURNED")));
    }

    @Test void aWhollyReturnedCashOrderFailsItsPaymentAndReopensTheUsedBook() throws Exception {
        Order o = order("COD");
        Person admin = admin();
        ship(o, o.seller());
        ship(o, o.owner());
        // The whole order moves together from the admin page.
        post(admin, "/admin/orders/{id}/status", "DELIVERY_FAILED", "Wrong address", o.id());
        assertEquals("DELIVERY_FAILED", orderStatus(o));
        assertEquals("FAILED", payment(o, "status"));
        assertEquals("CLOSED", listingStatus(o));

        assertTrue(page(admin, "/admin/orders/" + o.id()).contains("<option value=\"RETURNED\""));
        post(admin, "/admin/orders/{id}/status", "RETURNED", "", o.id());

        assertEquals("RETURNED", orderStatus(o));
        assertEquals("FAILED", payment(o, "status"));
        assertEquals(5, stock(o.book()));
        assertEquals("AVAILABLE", listingStatus(o));
        assertTrue(commissionReversed(o));
        String buyerPage = page(o.buyer(), "/buyer/orders/" + o.id());
        assertTrue(buyerPage.contains("Payment: Cash on delivery, not collected"));
        assertFalse(buyerPage.contains("Retry payment"));
        assertFalse(buyerPage.contains("Cancel order"));
        assertRefused(o.buyer(), () -> payments.pay(o.buyer().email(), o.id(), "MOCK", "again-" + o.id(), null),
                "can no longer be paid");
        assertRefused(admin, () -> tracking.advance(o.id(), RETURNED), "different statuses");
        assertEquals(5, stock(o.book()));

        // A returned order no longer counts against the buyer's open unpaid orders, and the used book sells again.
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*)::integer FROM purchase_order WHERE buyer_id=? "
                + "AND status NOT IN ('DELIVERED','RETURNED','CANCELLED')", Integer.class, o.buyer().id()));
        cartListing(o.buyer(), o.listing());
        as(o.buyer(), () -> checkout.place(o.buyer().email(), "Recipient", "01234567890", "Dhaka", java.util.UUID.randomUUID()));
        assertEquals("CLOSED", listingStatus(o));
    }

    @Test void aPaidOnlineParcelKeepsItsPaymentUntilAnAdminRefundsIt() {
        Order o = order("MOCK");
        ship(o, o.owner());
        move(o, o.owner(), DELIVERY_FAILED);
        run(admin(), () -> shipments.adminAdvance(o.id(), o.owner().id(), RETURNED));

        assertEquals("COMPLETED", payment(o, "status"));
        assertEquals("0.00", payment(o, "refunded_amount"));
        assertEquals("AVAILABLE", listingStatus(o));
        assertTrue(commissionReversed(o));
        assertEquals("PROCESSING", orderStatus(o), "the other parcel has not started");
    }

    @Test void onlyTheShipmentsSellerOrAnAdminReportsAndOnlyAfterShipping() throws Exception {
        Order o = order("COD");
        move(o, o.seller(), PROCESSING);
        assertRefused(o.seller(), () -> shipments.advance(o.seller().email(), o.id(), DELIVERY_FAILED), "transition is invalid");
        ship(o, o.owner());
        assertRefused(o.owner(), () -> shipments.advance(o.owner().email(), o.id(), RETURNED), "Sellers cannot");
        assertRefused(o.owner(), () -> shipments.advance(o.owner().email(), o.id(), DELIVERED), "Sellers cannot");
        assertRefused(o.owner(), () -> shipments.advance(o.owner().email(), o.id(), DELIVERY_FAILED, "x".repeat(501)),
                "at most 500");
        Person stranger = seller();
        assertRefused(stranger, () -> shipments.advance(stranger.email(), o.id(), DELIVERY_FAILED), "Shipment not found.");
        assertEquals(403, mvc.perform(form(o.buyer(), "/admin/orders/{id}/shipments/{seller}/status", o.id(), o.owner().id())
                .param("status", "DELIVERY_FAILED")).andReturn().getResponse().getStatus());
        assertEquals("SHIPPED", shipmentStatus(o, o.owner()));
    }

    @Test void simultaneousReturnConfirmationsRestockOnce() throws Exception {
        Person admin = admin();
        for (int round = 0; round < 5; round++) {
            Order o = order("COD");
            ship(o, o.seller());
            move(o, o.seller(), DELIVERY_FAILED);
            List<Person> people = new ArrayList<>();
            List<Runnable> actions = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                boolean bySeller = i % 2 == 0;
                people.add(bySeller ? o.seller() : admin);
                actions.add(bySeller
                        ? () -> shipments.advance(o.seller().email(), o.id(), RETURNED)
                        : () -> shipments.adminAdvance(o.id(), o.seller().id(), RETURNED));
            }

            List<Integer> results = together(people, actions);

            // Sellers are refused outright (400); of the three admins, one restocks and the other two find it done (409).
            assertEquals(1, results.stream().filter(r -> r == null).count());
            assertEquals(2, results.stream().filter(r -> r != null && r == 409).count());
            assertEquals(3, results.stream().filter(r -> r != null && r == 400).count());
            assertEquals(5, stock(o.book()));
        }
    }

    @Test void theLastTwoParcelsResolvedAtOnceSettleTheCashPaymentOnce() throws Exception {
        Person admin = admin();
        for (int round = 0; round < 8; round++) {
            Order o = order("COD");
            ship(o, o.seller());
            ship(o, o.owner());

            List<Integer> results = together(List.of(admin, o.owner()), List.of(
                    () -> shipments.adminAdvance(o.id(), o.seller().id(), DELIVERED),
                    () -> shipments.advance(o.owner().email(), o.id(), DELIVERY_FAILED)));

            assertNull(results.get(0));
            assertNull(results.get(1));
            assertEquals("COMPLETED", payment(o, "status"));
            assertEquals("200.00", payment(o, "collected_amount"));
            assertEquals("DELIVERY_FAILED", orderStatus(o));
        }
    }
}
