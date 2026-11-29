package com.example.EPustok.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * A seller who does not hold a shipment gets the same 404 whether the order is paid, unpaid or unknown, so the
 * response does not reveal whether someone else's order has been paid.
 */
class ShipmentOwnershipIT extends FulfilmentIT {

    @Test void aStrangerLearnsNothingAboutAnOrderTheyHaveNoShipmentFor() {
        Order paid = order("MOCK");
        Person seller = seller();
        Person buyer = buyer();
        long book = book(seller, unique("book"), "100.00", 5);
        cartBook(buyer, book, 1);
        UUID unpaid = as(buyer, () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka",
                UUID.randomUUID(), null, "MOCK").orderId());
        Person stranger = seller();

        String forPaid = refusal(stranger, paid.id(), OrderTracking.Status.PROCESSING);
        String forUnpaid = refusal(stranger, unpaid, OrderTracking.Status.PROCESSING);
        String forUnknown = refusal(stranger, UUID.randomUUID(), OrderTracking.Status.PROCESSING);

        assertEquals("Shipment not found.", forPaid);
        assertEquals(forUnknown, forPaid);
        assertEquals(forUnpaid, forPaid);
        assertEquals("PLACED", shipmentStatus(paid, paid.seller()), "the refused calls changed nothing");

        var refusedAdmin = assertThrows(ResponseStatusException.class,
                () -> run(admin(), () -> shipments.adminAdvance(unpaid, stranger.id(), OrderTracking.Status.PROCESSING)));
        assertEquals(HttpStatus.NOT_FOUND, refusedAdmin.getStatusCode());
        assertEquals("Shipment not found.", refusedAdmin.getReason());
    }

    @Test void theRealSellerStillLearnsWhyAnUnpaidOrderCannotShip() {
        Person seller = seller();
        Person buyer = buyer();
        long book = book(seller, unique("book"), "100.00", 5);
        cartBook(buyer, book, 1);
        UUID unpaid = as(buyer, () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka",
                UUID.randomUUID(), null, "MOCK").orderId());

        var ex = assertThrows(ResponseStatusException.class,
                () -> run(seller, () -> shipments.advance(seller.email(), unpaid, OrderTracking.Status.PROCESSING)));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals("The order has not been paid yet", ex.getReason());
    }

    private String refusal(Person who, UUID id, OrderTracking.Status status) {
        var ex = assertThrows(ResponseStatusException.class, () -> run(who, () -> shipments.advance(who.email(), id, status)));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        return ex.getReason();
    }
}
