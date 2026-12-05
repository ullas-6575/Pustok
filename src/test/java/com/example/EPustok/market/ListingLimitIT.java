package com.example.EPustok.market;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.EPustok.identity.AuthRateLimiter;
import com.example.EPustok.support.WebIT;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** One account can add only so many books and used-book listings in a window; the counters are in PostgreSQL. */
class ListingLimitIT extends WebIT {
    private static final int LIMIT = 30;

    private MockHttpServletRequestBuilder listing(Person who, String title) {
        return form(who, "/resell").param("listingType", "EXCHANGE").param("title", title)
                .param("author", "Author").param("bookCondition", "GOOD");
    }

    private String flash(MockHttpServletRequestBuilder request) throws Exception {
        return String.valueOf(mvc.perform(request).andReturn().getFlashMap().get("message"));
    }

    private int listings(Person who) {
        return jdbc.queryForObject("SELECT COUNT(*)::integer FROM marketplace_resell_listings WHERE user_id=?",
                Integer.class, who.id());
    }

    private int books(Person who) {
        return jdbc.queryForObject("SELECT COUNT(*)::integer FROM book WHERE seller_id=?", Integer.class, who.id());
    }

    @Test void booksAndUsedListingsShareOneLimitAndEditingStaysPossible() throws Exception {
        Person seller = seller();
        long category = category();
        long existing = book(seller, unique("old"), "10.00", 1);

        // A rejected form is not counted.
        mvc.perform(listing(seller, ""));
        for (int i = 0; i < LIMIT - 1; i++) {
            mvc.perform(listing(seller, "swap " + i));
        }
        assertEquals("Book added to your shelf.", flash(newBook(seller, category, "last allowed")));
        assertEquals(LIMIT - 1, listings(seller));

        assertEquals(AuthRateLimiter.LISTING_THROTTLED, flash(listing(seller, "one too many")));
        assertEquals(AuthRateLimiter.LISTING_THROTTLED, flash(newBook(seller, category, "one too many")));
        assertEquals(LIMIT - 1, listings(seller));
        assertEquals(2, books(seller));

        assertEquals("Book updated.", flash(newBook(seller, category, "renamed")
                .param("id", String.valueOf(existing)).param("version", "0")));
        Person other = buyer();
        mvc.perform(listing(other, "unaffected"));
        assertEquals(1, listings(other));
    }

    private MockHttpServletRequestBuilder newBook(Person seller, long category, String title) {
        return form(seller, "/seller/books").param("title", title).param("author", "Author").param("price", "10.00")
                .param("stock", "1").param("categoryId", String.valueOf(category));
    }
}
