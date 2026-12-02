package com.example.EPustok.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;

import com.example.EPustok.cart.CartService;
import com.example.EPustok.support.WebIT;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Caps on open unpaid orders, quantity per line and order totals (defaults: 5 orders, 20 copies). */
class OrderLimitsIT extends WebIT {

    @Autowired CheckoutService checkout;
    @Autowired CartService cart;

    private UUID order(Person buyer) {
        return as(buyer, () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka", UUID.randomUUID()));
    }

    @Test void buyerCannotHoldMoreThanFiveUnpaidOrders() {
        Person seller = seller();
        Person buyer = buyer();
        long book = book(seller, unique("book"), "10.00", 50);
        UUID first = null;
        for (int i = 0; i < 5; i++) {
            cartBook(buyer, book, 1);
            UUID id = order(buyer);
            first = first == null ? id : first;
        }
        cartBook(buyer, book, 1);

        var ex = assertThrows(ResponseStatusException.class, () -> order(buyer));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertTrue(ex.getReason().contains("unpaid orders"));
        assertEquals(45, stock(book));

        // A paid order no longer counts against the cap.
        jdbc.update("INSERT INTO payment_payments(order_id,gateway,amount,status,idempotency_key) VALUES (?,'MOCK',10,'COMPLETED',?)",
                first, UUID.randomUUID().toString());
        order(buyer);
        assertEquals(44, stock(book));
    }

    @Test void failedDeliveriesAndUnretryablePaymentsDoNotCountAgainstTheCap() {
        Person seller = seller();
        Person buyer = buyer();
        long book = book(seller, unique("book"), "10.00", 50);
        List<UUID> open = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            cartBook(buyer, book, 1);
            open.add(order(buyer));
        }
        cartBook(buyer, book, 1);
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () -> order(buyer)).getStatusCode());

        // A cash parcel that could not be delivered: the order is DELIVERY_FAILED and its cash payment has failed.
        jdbc.update("UPDATE purchase_order SET status='DELIVERY_FAILED' WHERE id=?", open.get(0));
        jdbc.update("INSERT INTO payment_payments(order_id,gateway,amount,status,idempotency_key) VALUES (?,'COD',10,'FAILED',?)",
                open.get(0), UUID.randomUUID().toString());
        // A failed online payment on a PLACED order can still be retried, so that order still counts.
        jdbc.update("INSERT INTO payment_payments(order_id,gateway,amount,status,idempotency_key) VALUES (?,'MOCK',10,'FAILED',?)",
                open.get(1), UUID.randomUUID().toString());
        // A failed payment on an order that has moved on cannot be retried, so that order does not count.
        jdbc.update("UPDATE purchase_order SET status='PROCESSING' WHERE id=?", open.get(2));
        jdbc.update("INSERT INTO payment_payments(order_id,gateway,amount,status,idempotency_key) VALUES (?,'MOCK',10,'FAILED',?)",
                open.get(2), UUID.randomUUID().toString());

        // The refused order left its cart item behind, so the next one needs no new cart row.
        order(buyer);
        cartBook(buyer, book, 1);
        order(buyer);
        cartBook(buyer, book, 1);
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () -> order(buyer)).getStatusCode());
    }

    @Test void quantityPerLineIsCappedInCartAndAtCheckout() throws Exception {
        Person seller = seller();
        Person buyer = buyer();
        long book = book(seller, unique("book"), "10.00", 100);

        var ex = assertThrows(ResponseStatusException.class, () -> run(buyer, () -> cart.add(buyer.email(), book, 21)));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        run(buyer, () -> cart.add(buyer.email(), book, 20));
        assertThrows(ResponseStatusException.class, () -> run(buyer, () -> cart.add(buyer.email(), book, 1)));
        // A huge quantity is refused, not a numeric overflow.
        mvc.perform(form(buyer, "/buyer/cart/add").param("bookId", Long.toString(book)).param("quantity", "2147483647"))
                .andExpect(flash().attributeExists("cartError"));

        jdbc.update("UPDATE cart_item SET quantity=21 WHERE user_id=?", buyer.id());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () -> order(buyer)).getStatusCode());
        assertEquals(100, stock(book));
    }

    @Test void oversizedLegacyTotalIsAConflictNotAServerError() {
        Person seller = seller();
        Person buyer = buyer();
        long book = book(seller, unique("book"), "9999999999.99", 100);
        cartBook(buyer, book, 20);

        var ex = assertThrows(ResponseStatusException.class, () -> order(buyer));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals(100, stock(book));
    }
}
