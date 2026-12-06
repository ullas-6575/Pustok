package com.example.EPustok.market;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;

import com.example.EPustok.support.WebIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Inputs that used to reach the database as invalid numbers or broken references. */
class PagingAndLimitsIT extends WebIT {

    @Autowired Categories categories;

    private int status(Person who, String url) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(url).with(signedIn(who))).andReturn().getResponse().getStatus();
    }

    @Test void hugeAndNegativePageNumbersAreNotServerErrors() throws Exception {
        Person buyer = buyer();
        Person seller = seller();
        Person admin = admin();
        book(seller, unique("book"), "10.00", 1);
        for (String page : new String[] {"2147483647", "-5"}) {
            assertEquals(200, status(buyer, "/catalog?page=" + page));
            assertEquals(200, status(buyer, "/catalog?type=resell&page=" + page));
            assertEquals(200, status(admin, "/admin/applications?page=" + page));
            assertEquals(400, status(buyer, "/buyer/orders?page=" + page));
            assertEquals(400, status(seller, "/seller/orders?page=" + page));
            assertEquals(400, status(admin, "/admin/orders?page=" + page));
        }
        assertEquals(400, status(buyer, "/catalog?page=99999999999999999999"));
    }

    @Test void oversizedPriceAndStockAreRefused() throws Exception {
        Person seller = seller();
        String category = Long.toString(category());
        for (String[] values : new String[][] {{"1000000.01", "1"}, {"99999999999", "1"}, {"10", "1000001"}, {"10", "99999999999"}}) {
            mvc.perform(form(seller, "/seller/books").param("title", "T").param("author", "A")
                    .param("price", values[0]).param("stock", values[1]).param("categoryId", category))
                    .andExpect(flash().attributeExists("error"));
        }
        mvc.perform(form(seller, "/resell").param("listingType", "RESELL").param("title", "T").param("author", "A")
                .param("bookCondition", "GOOD").param("price", "1000000.01"))
                .andExpect(flash().attributeExists("error"));
        long listing = resell(seller, unique("used"), "10.00");
        mvc.perform(form(seller, "/resell/{id}/edit", listing).param("bookCondition", "GOOD").param("price", "99999999999"))
                .andExpect(flash().attributeExists("error"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM book WHERE seller_id=?", Integer.class, seller.id()));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM marketplace_resell_listings WHERE user_id=?", Integer.class, seller.id()));
    }

    /** The exception the category delete handler catches when a book arrives after its check. */
    @Test void deletingACategoryThatGainedABookRaisesAnIntegrityViolation() {
        long book = book(seller(), unique("book"), "10.00", 1);
        long category = jdbc.queryForObject("SELECT category_id FROM book WHERE id=?", Long.class, book);

        assertThrows(DataIntegrityViolationException.class, () -> categories.deleteById(category));
        assertEquals(1, stock(book));
    }

    @Test void databaseRefusesAnAvailableResellListingWithoutAPositivePrice() {
        Person owner = buyer();
        assertThrows(DataIntegrityViolationException.class, () -> resell(owner, "free", "0"));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "INSERT INTO marketplace_resell_listings(user_id,listing_type,title,author,book_condition) VALUES (?,'RESELL','t','a','GOOD')",
                owner.id()));
    }
}
