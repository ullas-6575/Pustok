package com.example.EPustok.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.EPustok.support.WebIT;
import java.math.BigDecimal;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Checkout with used books, rendered and submitted through the real pages. */
class CheckoutFlowIT extends WebIT {

    private static String expectedTotal(String html) {
        var matcher = Pattern.compile("name=\"expectedTotal\" value=\"([0-9.]+)\"").matcher(html);
        assertTrue(matcher.find(), "checkout page must post the total the buyer saw");
        return matcher.group(1);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder checkout(Person buyer, String total) {
        return form(buyer, "/buyer/checkout").param("name", "Recipient").param("phone", "01234567890")
                .param("address", "Dhaka").param("gateway", "COD").param("expectedTotal", total);
    }

    @Test void resellOnlyCartCanBeCheckedOut() throws Exception {
        Person owner = buyer();
        Person buyer = buyer();
        String title = unique("used");
        long listing = resell(owner, title, "180.00");
        cartListing(buyer, listing);

        String html = page(buyer, "/buyer/checkout");
        assertTrue(html.contains(title));
        assertFalse(html.contains("Your cart is empty."));
        assertEquals("180.00", expectedTotal(html));
        // Online gateways are off by default, so they are not offered.
        assertFalse(html.contains("value=\"BKASH\""));
        assertFalse(html.contains("value=\"NAGAD\""));
        assertFalse(html.contains("value=\"MOCK\""));

        var response = mvc.perform(checkout(buyer, "180.00")).andReturn().getResponse();
        assertEquals(302, response.getStatus());
        assertEquals("CLOSED", text("SELECT status FROM marketplace_resell_listings WHERE id=?", listing));
        assertTrue(page(buyer, response.getRedirectedUrl()).contains(title));
    }

    @Test void mixedCartTotalsBothKindsAlsoOnTheErrorPath() throws Exception {
        Person seller = seller();
        Person owner = buyer();
        Person buyer = buyer();
        String newTitle = unique("new");
        String usedTitle = unique("used");
        long book = book(seller, newTitle, "125.50", 5);
        long listing = resell(owner, usedTitle, "80.00");
        cartBook(buyer, book, 2);
        cartListing(buyer, listing);

        String html = page(buyer, "/buyer/checkout");
        assertEquals("331.00", expectedTotal(html));
        assertTrue(page(buyer, "/buyer/cart").contains(usedTitle));

        String error = mvc.perform(checkout(buyer, "1.00")).andReturn().getResponse().getContentAsString();
        assertTrue(error.contains("Prices changed"));
        assertTrue(error.contains(usedTitle) && error.contains(newTitle));
        assertEquals("331.00", expectedTotal(error));
        assertEquals(5, stock(book));

        assertEquals(302, mvc.perform(checkout(buyer, "331.00")).andReturn().getResponse().getStatus());
        assertEquals(0, new BigDecimal("331.00").compareTo(jdbc.queryForObject(
                "SELECT total FROM purchase_order WHERE buyer_id=?", BigDecimal.class, buyer.id())));
        assertEquals(3, stock(book));
        assertEquals("COD", text("SELECT payment_method FROM purchase_order WHERE buyer_id=?", buyer.id()));
    }

    @Test void disabledGatewayIsRejectedByTheServerAndNothingIsOrdered() throws Exception {
        Person owner = buyer();
        Person buyer = buyer();
        cartListing(buyer, resell(owner, unique("used"), "10.00"));

        String html = mvc.perform(form(buyer, "/buyer/checkout").param("name", "Recipient")
                .param("phone", "01234567890").param("address", "Dhaka").param("gateway", "BKASH"))
                .andReturn().getResponse().getContentAsString();

        assertTrue(html.contains("Choose a valid payment method."));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order WHERE buyer_id=?", Integer.class, buyer.id()));
    }
}
