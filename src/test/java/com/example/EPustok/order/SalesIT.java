package com.example.EPustok.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.EPustok.support.WebIT;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A BUYER who sold a used book sees the sale and ships it. */
class SalesIT extends WebIT {

    @Autowired CheckoutService checkout;

    @Test void buyerWhoSoldAUsedBookCanSeeAndFulfilTheSale() throws Exception {
        Person owner = buyer();
        Person buyer = buyer();
        String title = unique("used");
        cartListing(buyer, resell(owner, title, "70.00"));
        UUID id = as(buyer, () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka", UUID.randomUUID()));

        // No payment recorded yet: the sale is listed, with no button that would fail.
        String waiting = page(owner, "/seller/orders");
        assertTrue(waiting.contains(title));
        assertTrue(waiting.contains("Waiting for the buyer"));
        assertFalse(waiting.contains("Start processing</button>"));
        assertTrue(waiting.contains("<span>Sales</span>"));

        jdbc.update("INSERT INTO payment_payments(order_id,gateway,amount,status,idempotency_key) VALUES (?,'COD',70,'PENDING',?)",
                id, UUID.randomUUID().toString());
        assertTrue(page(owner, "/seller/orders").contains("Start processing"));
        mvc.perform(form(owner, "/seller/orders/{id}/status", id).param("status", "PROCESSING"));
        assertEquals("PROCESSING", text("SELECT status FROM seller_shipment WHERE order_id=?", id));
        assertTrue(page(owner, "/seller/orders").contains("Mark as shipped"));
        mvc.perform(form(owner, "/seller/orders/{id}/status", id).param("status", "SHIPPED"));
        assertEquals("SHIPPED", text("SELECT status FROM purchase_order WHERE id=?", id));

        // Someone else's sales stay private, and the buyer's other pages are unaffected.
        assertFalse(page(buyer(), "/seller/orders").contains(title));
        mvc.perform(form(buyer(), "/seller/orders/{id}/status", id).param("status", "SHIPPED"));
        assertEquals("SHIPPED", text("SELECT status FROM seller_shipment WHERE order_id=?", id));
    }
}
