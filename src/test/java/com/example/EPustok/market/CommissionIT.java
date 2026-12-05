package com.example.EPustok.market;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.EPustok.order.CheckoutService;
import com.example.EPustok.support.TestListing;
import com.example.EPustok.support.WebIT;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.TestPropertySource;

/** The commission snapshot on real PostgreSQL, with a configured flat rate and one category rate. */
@TestPropertySource(properties = {"market.commission.flat-rate-percent=5",
        "market.commission.category-rates=" + CommissionIT.CATEGORY + "=12.5"})
class CommissionIT extends WebIT {

    static final String CATEGORY = "Commission Textbooks";

    @Autowired CheckoutService checkout;

    private long textbooks() {
        jdbc.update("INSERT INTO category(name) VALUES (?) ON CONFLICT (name) DO NOTHING", CATEGORY);
        return jdbc.queryForObject("SELECT id FROM category WHERE name=?", Long.class, CATEGORY);
    }

    private BigDecimal amount(UUID order, String title, String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM order_item WHERE order_id=? AND title=?",
                BigDecimal.class, order, title);
    }

    @Test void checkoutStoresTheCommissionSnapshotWithoutChangingTheBuyersPrice() throws Exception {
        Person seller = seller();
        Person owner = seller();
        Person buyer = buyer();
        Person admin = admin();
        String textbook = unique("textbook");
        String novel = unique("novel");
        String fresh = unique("new");
        cartListing(buyer, TestListing.builder().ownerId(owner.id()).title(textbook)
                .price(new BigDecimal("199.99")).categoryId(textbooks()).build().insert(jdbc));
        cartListing(buyer, TestListing.builder().ownerId(owner.id()).title(novel)
                .price(new BigDecimal("10.10")).build().insert(jdbc));
        cartBook(buyer, book(seller, fresh, "100.00", 3), 1);

        UUID order = as(buyer, () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka", UUID.randomUUID()));

        // 199.99 x 12.5% = 24.99875 and 10.10 x 5% = 0.505, both rounded half up.
        assertEquals(new BigDecimal("12.50"), amount(order, textbook, "commission_rate"));
        assertEquals(new BigDecimal("25.00"), amount(order, textbook, "commission_amount"));
        assertEquals(new BigDecimal("5.00"), amount(order, novel, "commission_rate"));
        assertEquals(new BigDecimal("0.51"), amount(order, novel, "commission_amount"));
        assertNull(amount(order, fresh, "commission_rate"));
        assertNull(amount(order, fresh, "commission_amount"));
        assertEquals("310.09", text("SELECT total::text FROM purchase_order WHERE id=?", order));

        String sales = page(owner, "/seller/orders");
        assertTrue(sales.contains("Pustok commission (12.50%) BDT 25.00"));
        assertTrue(sales.contains("You receive BDT 174.99"));
        assertFalse(page(seller, "/seller/orders").contains("commission ("));

        String adminPage = page(admin, "/admin/orders/" + order);
        assertTrue(adminPage.contains("Resale commission (5.00%): BDT 0.51"));
        assertTrue(adminPage.contains("Resale commission on this order: BDT 25.51"));
        String buyerPage = page(buyer, "/buyer/orders/" + order);
        assertFalse(buyerPage.toLowerCase().contains("commission"));
        assertTrue(buyerPage.contains("BDT 310.09"));

        // The snapshot stays after the category is removed.
        jdbc.update("DELETE FROM category WHERE name=?", CATEGORY);
        assertEquals(new BigDecimal("25.00"), amount(order, textbook, "commission_amount"));
    }

    @Test void listingFormStoresTheChosenCategoryForResaleOnly() throws Exception {
        Person owner = seller();
        long category = textbooks();
        assertTrue(page(owner, "/resell").contains(CATEGORY));

        for (String type : new String[] {"RESELL", "EXCHANGE"}) {
            mvc.perform(form(owner, "/resell").param("listingType", type).param("title", type + owner.id())
                    .param("author", "Author").param("bookCondition", "GOOD").param("price", "50.00")
                    .param("categoryId", Long.toString(category)));
        }

        assertEquals(category, jdbc.queryForObject(
                "SELECT category_id FROM marketplace_resell_listings WHERE title=?", Long.class, "RESELL" + owner.id()));
        assertNull(jdbc.queryForObject(
                "SELECT category_id FROM marketplace_resell_listings WHERE title=?", Long.class, "EXCHANGE" + owner.id()));
    }

    @Test void newAndEditedResaleListingsNeedACategoryWhileOldOnesKeepTheFlatRate() throws Exception {
        Person owner = seller();
        long category = textbooks();
        String title = unique("legacy");
        mvc.perform(form(owner, "/resell").param("listingType", "RESELL").param("title", title).param("author", "A")
                .param("bookCondition", "GOOD").param("price", "40.00"));
        assertEquals("0", text("SELECT COUNT(*)::text FROM marketplace_resell_listings WHERE title=?", title));

        long legacy = resell(owner, title, "40.00");
        String page = page(owner, "/resell");
        assertTrue(page.contains("This listing has no category"));

        // Saving without a category, or with one that does not exist, changes nothing.
        for (String wrong : new String[] {"", "999999999"}) {
            mvc.perform(form(owner, "/resell/{id}/edit", legacy).param("bookCondition", "FAIR").param("price", "45.00")
                    .param("categoryId", wrong));
        }
        assertEquals("40.00", text("SELECT price::text FROM marketplace_resell_listings WHERE id=?", legacy));

        // Unedited, it still sells at the flat rate.
        Person buyer = buyer();
        String other = unique("unedited");
        cartListing(buyer, resell(owner, other, "100.00"));
        UUID order = as(buyer, () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka", UUID.randomUUID()));
        assertEquals(new BigDecimal("5.00"), amount(order, other, "commission_rate"));

        mvc.perform(form(owner, "/resell/{id}/edit", legacy).param("bookCondition", "FAIR").param("price", "45.00")
                .param("categoryId", Long.toString(category)));
        assertEquals(category, jdbc.queryForObject(
                "SELECT category_id FROM marketplace_resell_listings WHERE id=?", Long.class, legacy));
        assertEquals("45.00", text("SELECT price::text FROM marketplace_resell_listings WHERE id=?", legacy));
        assertFalse(page(owner, "/resell").contains("This listing has no category"));
    }

    @Test void databaseRefusesAHalfRecordedOrOversizedCommission() {
        Person owner = buyer();
        Person buyer = buyer();
        String title = unique("used");
        cartListing(buyer, TestListing.builder().ownerId(owner.id()).title(title).build().insert(jdbc));
        UUID order = as(buyer, () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka", UUID.randomUUID()));

        for (String change : new String[] {"commission_rate=NULL", "commission_amount=NULL",
                "commission_amount=100.01", "commission_rate=101"}) {
            assertThrows(DataIntegrityViolationException.class,
                    () -> jdbc.update("UPDATE order_item SET " + change + " WHERE order_id=?", order), change);
        }
    }
}
