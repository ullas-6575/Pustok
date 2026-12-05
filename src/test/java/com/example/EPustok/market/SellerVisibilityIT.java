package com.example.EPustok.market;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.EPustok.cart.CartService;
import com.example.EPustok.order.CheckoutService;
import com.example.EPustok.support.WebIT;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.server.ResponseStatusException;

/** Disabled or demoted sellers: hidden and unsellable everywhere, and a rejected seller can apply again. */
class SellerVisibilityIT extends WebIT {

    @Autowired CartService cart;
    @Autowired CheckoutService checkout;
    @Autowired MarketService market;

    private void demote(Person seller) {
        jdbc.update("DELETE FROM identity_user_roles WHERE user_id=? AND role_name='MERCHANT'", seller.id());
        jdbc.update("UPDATE seller_profile SET status='REJECTED' WHERE id=?", seller.id());
    }

    private void disable(Person person) {
        jdbc.update("UPDATE identity_users SET enabled=FALSE WHERE id=?", person.id());
    }

    private void assertHiddenAndUnsellable(java.util.function.Consumer<Person> block) throws Exception {
        Person seller = seller();
        Person buyer = buyer();
        String title = unique("hidden");
        long book = book(seller, title, "10.00", 5);
        run(buyer, () -> cart.add(buyer.email(), book, 1));
        assertTrue(page(buyer, "/catalog?q=" + title).contains(title));
        assertTrue(page(buyer, "/").contains(title));
        page(buyer, "/catalog/books/" + book);

        block.accept(seller);

        assertFalse(page(buyer, "/catalog?q=" + title).contains(">" + title + "<"));
        assertFalse(page(buyer, "/").contains(title));
        assertEquals(404, mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/catalog/books/{id}", book).with(signedIn(buyer))).andReturn().getResponse().getStatus());
        assertThrows(ResponseStatusException.class, () -> run(buyer, () -> cart.add(buyer.email(), book, 1)));
        assertThrows(ResponseStatusException.class, () -> run(buyer, () -> cart.update(buyer.email(), book, 2)));
        assertFalse(as(buyer, () -> cart.items(buyer.email())).get(0).available());
        String cartPage = page(buyer, "/buyer/cart");
        assertTrue(cartPage.contains("no longer available"));
        assertTrue(page(buyer, "/buyer/checkout").contains("No longer available"));
        var ex = assertThrows(ResponseStatusException.class, () -> as(buyer,
                () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka", UUID.randomUUID())));
        assertTrue(ex.getReason().contains("no longer available"));
        assertEquals(5, stock(book));
    }

    @Test void demotedSellersBooksAreHiddenAndCannotBeBought() throws Exception {
        assertHiddenAndUnsellable(this::demote);
    }

    @Test void disabledSellersBooksAreHiddenAndCannotBeBought() throws Exception {
        assertHiddenAndUnsellable(this::disable);
    }

    @Test void disabledOwnersListingsAreHiddenAndCannotBeBoughtOrOfferedOn() throws Exception {
        Person owner = buyer();
        Person buyer = buyer();
        String title = unique("listing");
        long used = resell(owner, title + " used", "10.00");
        long swap = exchange(owner, title + " swap");
        run(buyer, () -> cart.addResell(buyer.email(), used));
        assertTrue(page(buyer, "/catalog?q=" + title).contains(title + " used"));

        disable(owner);

        String catalog = page(buyer, "/catalog?q=" + title);
        assertFalse(catalog.contains(title + " used") || catalog.contains(title + " swap"));
        Person other = buyer();
        assertThrows(ResponseStatusException.class, () -> run(other, () -> cart.addResell(other.email(), used)));
        assertFalse(as(buyer, () -> cart.resellItems(buyer.email())).get(0).isAvailable());
        assertTrue(page(buyer, "/buyer/cart").contains("no longer available"));
        assertThrows(ResponseStatusException.class, () -> as(buyer,
                () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka", UUID.randomUUID())));
        assertThrows(ResponseStatusException.class,
                () -> run(other, () -> market.makeExchangeOffer(other.email(), swap, "T", "A")));
        assertEquals("AVAILABLE", text("SELECT status FROM marketplace_resell_listings WHERE id=?", used));
    }

    @Test void noPageOffersASellerTheirOwnBook() throws Exception {
        Person seller = seller();
        String title = unique("own");
        long book = book(seller, title, "10.00", 5);
        String addForm = "name=\"bookId\" value=\"" + book + "\"";

        String home = page(seller, "/");
        assertTrue(home.contains(title));
        assertFalse(home.contains(addForm));
        assertFalse(page(seller, "/catalog?q=" + title).contains(addForm));
        assertFalse(page(seller, "/catalog/books/" + book).contains(addForm));
        assertTrue(page(buyer(), "/").contains(addForm));
    }

    @Test void demotedSellerWithBooksCanApplyAgain() {
        Person seller = seller();
        long book = book(seller, unique("kept"), "10.00", 1);
        demote(seller);
        Person demoted = new Person(seller.id(), seller.email(), seller.name(), "BUYER");

        run(demoted, () -> market.apply(demoted.email(), "New shop", "01700000000", "Khulna"));

        assertEquals("PENDING", text("SELECT status FROM seller_profile WHERE id=?", seller.id()));
        assertEquals("New shop", text("SELECT shop_name FROM seller_profile WHERE id=?", seller.id()));
        assertEquals(1, stock(book));
        Person admin = admin();
        run(admin, () -> market.decide(seller.id(), true));
        assertEquals("BUYER,MERCHANT", text("SELECT string_agg(role_name, ',' ORDER BY role_name) FROM identity_user_roles WHERE user_id=?", seller.id()));
    }
}
