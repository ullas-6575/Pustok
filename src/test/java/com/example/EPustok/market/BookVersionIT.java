package com.example.EPustok.market;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;

import com.example.EPustok.order.CheckoutService;
import com.example.EPustok.support.WebIT;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** A seller's stale edit must not overwrite stock that was sold in the meantime. */
class BookVersionIT extends WebIT {

    @Autowired CheckoutService checkout;
    @Autowired Books books;

    private MockHttpServletRequestBuilder edit(Person seller, long book, long version, int stock) {
        long category = jdbc.queryForObject("SELECT category_id FROM book WHERE id=?", Long.class, book);
        return form(seller, "/seller/books").param("id", Long.toString(book)).param("version", Long.toString(version))
                .param("title", "Edited").param("author", "Author").param("price", "11.00")
                .param("stock", Integer.toString(stock)).param("categoryId", Long.toString(category));
    }

    private void sellTwo(long book) {
        Person buyer = buyer();
        cartBook(buyer, book, 2);
        as(buyer, () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka", UUID.randomUUID()));
    }

    @Test void editFromBeforeASaleIsRejectedAndAFreshOneIsSaved() throws Exception {
        Person seller = seller();
        long book = book(seller, unique("book"), "10.00", 5);
        assertTrue(page(seller, "/seller/books").contains("name=\"version\" value=\"0\""));
        sellTwo(book);

        mvc.perform(edit(seller, book, 0, 5)).andExpect(flash().attributeExists("error"));
        assertEquals(3, stock(book));

        mvc.perform(edit(seller, book, 1, 8)).andExpect(flash().attribute("message", "Book updated."));
        assertEquals(8, stock(book));
        assertTrue(page(seller, "/seller/books").contains("name=\"version\" value=\"2\""));
    }

    @Test void saleBetweenLoadAndSaveFailsTheOptimisticLock() {
        long book = book(seller(), unique("book"), "10.00", 5);
        Book loaded = books.findById(book).orElseThrow();
        sellTwo(book);
        loaded.update("Stale", "Author", loaded.getPrice(), 5, loaded.getCategory());

        assertThrows(OptimisticLockingFailureException.class, () -> books.saveAndFlush(loaded));
        assertEquals(3, stock(book));
    }
}
