package com.example.EPustok;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.EPustok.order.CheckoutService;
import com.example.EPustok.support.WebIT;
import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/** The plan's end to end checks (section 6) on real PostgreSQL, and the API documentation's access rules. */
class RubricFlowIT extends WebIT {

    @Autowired CheckoutService checkout;

    private static String credentials(String email) {
        return "{\"name\":\"Reader\",\"email\":\"" + email + "\",\"password\":\"test-password-1\"}";
    }

    @Test void registerLoginTokenAndRoleChecks() throws Exception {
        String email = unique("api") + "@example.com";

        mvc.perform(post("/api/auth/register").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(credentials(email)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roles[0]").value("BUYER"));
        String body = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"test-password-1\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String bearer = "Bearer " + JsonPath.<String>read(body, "$.accessToken");

        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").header("Authorization", bearer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email));
        mvc.perform(get("/api/admin/users").header("Authorization", bearer)).andExpect(status().isForbidden());
        mvc.perform(get("/api/notifications").header("Authorization", bearer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(0));
        // A Bearer API call needs no CSRF token.
        mvc.perform(post("/api/notifications/read-all").header("Authorization", bearer)).andExpect(status().isOk());
    }

    @Test void categoryCrudSellerApprovalAndSellerBookCrud() throws Exception {
        Person admin = admin();
        Person applicant = buyer();
        String category = unique("category");

        mvc.perform(form(admin, "/admin/categories").param("name", category)).andExpect(status().is3xxRedirection());
        long categoryId = jdbc.queryForObject("SELECT id FROM category WHERE name=?", Long.class, category);
        mvc.perform(form(admin, "/admin/categories").param("id", Long.toString(categoryId)).param("name", category + "-renamed"));
        assertEquals(category + "-renamed", text("SELECT name FROM category WHERE id=?", categoryId));

        mvc.perform(form(applicant, "/buyer/seller-application").param("shopName", unique("shop"))
                .param("phone", "01234567890").param("address", "Dhaka"));
        mvc.perform(form(applicant, "/admin/applications/{id}", applicant.id()).param("approve", "true"))
                .andExpect(status().isForbidden());
        mvc.perform(form(admin, "/admin/applications/{id}", applicant.id()).param("approve", "true"));
        assertEquals("BUYER,MERCHANT", text("SELECT string_agg(role_name, ',' ORDER BY role_name) FROM identity_user_roles WHERE user_id=?", applicant.id()));
        Person seller = new Person(applicant.id(), applicant.email(), applicant.name(), "MERCHANT");

        String title = unique("title");
        mvc.perform(form(seller, "/seller/books").param("title", title).param("author", "Author").param("price", "120.00")
                .param("stock", "4").param("categoryId", Long.toString(categoryId)));
        long book = jdbc.queryForObject("SELECT id FROM book WHERE title=?", Long.class, title);
        assertTrue(page(seller, "/seller/books").contains(title));
        mvc.perform(form(buyer(), "/seller/books/{id}/delete", book)).andExpect(status().isForbidden());
        String version = text("SELECT version::text FROM book WHERE id=?", book);
        mvc.perform(form(seller, "/seller/books").param("id", Long.toString(book)).param("version", version)
                .param("title", title).param("author", "Author").param("price", "150.00").param("stock", "4")
                .param("categoryId", Long.toString(categoryId)));
        assertEquals("150.00", text("SELECT price::text FROM book WHERE id=?", book));
        mvc.perform(form(seller, "/seller/books/{id}/delete", book));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM book WHERE id=?", Integer.class, book));

        mvc.perform(form(admin, "/admin/categories/{id}/delete", categoryId));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM category WHERE id=?", Integer.class, categoryId));
    }

    @Test void aBuyerCannotReadAnotherBuyersOrder() throws Exception {
        Person seller = seller();
        Person buyer = buyer();
        cartBook(buyer, book(seller, unique("book"), "10.00", 2), 1);
        UUID order = as(buyer, () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka", UUID.randomUUID()));

        mvc.perform(get("/buyer/orders/{id}", order).with(signedIn(buyer))).andExpect(status().isOk());
        mvc.perform(get("/buyer/orders/{id}", order).with(signedIn(buyer()))).andExpect(status().isNotFound());
    }

    @Test void apiDocumentationNeedsALoginAndDescribesOnlyTheJsonApi() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/signin"));
        mvc.perform(get("/swagger-ui/index.html")).andExpect(redirectedUrl("/signin"));

        String docs = mvc.perform(get("/v3/api-docs").with(signedIn(buyer())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(docs.contains("\"/api/notifications\""));
        assertTrue(docs.contains("\"/api/auth/login\""));
        assertTrue(!docs.contains("\"/buyer/") && !docs.contains("\"/admin/orders"));
        // Swagger UI can only try writes with a Bearer token, so the description has to offer one.
        assertEquals("http", JsonPath.read(docs, "$.components.securitySchemes.bearer.type"));
        assertEquals("bearer", JsonPath.read(docs, "$.components.securitySchemes.bearer.scheme"));
        assertEquals("[{\"bearer\":[]}]", new com.fasterxml.jackson.databind.ObjectMapper()
                .writeValueAsString(JsonPath.<Object>read(docs, "$.security")));
        mvc.perform(get("/swagger-ui/index.html").with(signedIn(buyer()))).andExpect(status().isOk());
    }
}
