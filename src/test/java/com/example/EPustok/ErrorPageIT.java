package com.example.EPustok;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.example.EPustok.support.WebIT;
import jakarta.servlet.RequestDispatcher;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** The error view replaces the whitelabel page and shows nothing about the failure beyond its status. */
class ErrorPageIT extends WebIT {

    @Test void openingTheErrorAddressDirectlyIsANotFoundPageNotAServerError() throws Exception {
        for (var request : java.util.List.of(get("/error"), get("/error").with(
                org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("a@example.com")))) {
            var response = mvc.perform(request.accept(MediaType.TEXT_HTML)).andReturn().getResponse();
            assertEquals(404, response.getStatus());
            assertTrue(response.getContentAsString().contains("Page not found"), response.getContentAsString());
        }
        var json = mvc.perform(get("/error").accept(MediaType.APPLICATION_JSON)).andReturn().getResponse();
        assertEquals(404, json.getStatus());
        assertTrue(json.getContentAsString().contains("\"status\":404"), json.getContentAsString());
    }

    @Test void eachStatusHasAPageWithoutInternalDetails() throws Exception {
        var headings = Map.of(
                403, "You do not have access to this page",
                404, "Page not found",
                409, "That could not be completed",
                500, "Something went wrong",
                400, "The request could not be completed");
        for (var entry : headings.entrySet()) {
            var response = mvc.perform(get("/error").accept(MediaType.TEXT_HTML)
                            .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, entry.getKey())
                            .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/broken")
                            .requestAttr(RequestDispatcher.ERROR_MESSAGE, "secret-message")
                            .requestAttr(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("secret-exception")))
                    .andReturn().getResponse();
            String html = response.getContentAsString();
            assertEquals(entry.getKey(), response.getStatus());
            assertTrue(html.contains(entry.getValue()), html);
            assertFalse(html.contains("secret-"), html);
            assertFalse(html.contains("IllegalStateException"), html);
            assertFalse(html.contains("Whitelabel"), html);
        }
    }
}
