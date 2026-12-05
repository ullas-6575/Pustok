package com.example.EPustok.cart;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.ui.ExtendedModelMap;

class CartControllerTest {
    /** The page says "N books", like the navigation badge: two copies of one title are two books. */
    @Test void theCartCountsCopiesAndUsedBooks() {
        CartService cart = mock(CartService.class);
        when(cart.items("reader@example.com")).thenReturn(List.of(
                new CartService.Line(1, "One", "A", BigDecimal.TEN, 5, 2),
                new CartService.Line(2, "Two", "B", BigDecimal.TEN, 5, 1)));
        when(cart.resellItems("reader@example.com")).thenReturn(List.of(
                new CartService.ResellLine(3, "Used", "C", "GOOD", BigDecimal.ONE, "AVAILABLE")));
        ExtendedModelMap model = new ExtendedModelMap();

        new CartController(cart).view(new UsernamePasswordAuthenticationToken("reader@example.com", "pw"), model);

        assertEquals(4, model.getAttribute("totalCount"));
        assertEquals(new BigDecimal("31"), model.getAttribute("total"));
    }
}
