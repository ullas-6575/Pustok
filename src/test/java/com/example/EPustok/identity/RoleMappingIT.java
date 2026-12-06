package com.example.EPustok.identity;

import com.example.EPustok.support.WebIT;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The many-to-many mapping, admin role management and forced sign-out on real PostgreSQL. */
class RoleMappingIT extends WebIT {

    @Autowired UserRepository users;
    @Autowired RegistrationService registration;
    @Autowired AdminService accounts;
    @Autowired JwtService tokens;
    @Autowired PasswordEncoder passwords;

    private User account() {
        return registration.register("Reader", unique("roles") + "@example.com", "test-password-1");
    }

    private List<String> roles(long user) {
        return jdbc.queryForList("SELECT role_name FROM identity_user_roles WHERE user_id=? ORDER BY role_name",
                String.class, user);
    }

    private int version(long user) {
        return jdbc.queryForObject("SELECT token_version FROM identity_users WHERE id=?", Integer.class, user);
    }

    private String bearer(String email) {
        return "Bearer " + tokens.issue(email);
    }

    private void assertAccepted(String bearer, boolean accepted) throws Exception {
        mvc.perform(get("/api/auth/me").header("Authorization", bearer))
                .andExpect(accepted ? status().isOk() : status().isUnauthorized());
    }

    @Test void registrationStoresTheBuyerRoleInTheJoinTable() {
        User user = account();
        assertEquals(List.of("BUYER"), roles(user.getId()));
        assertEquals(EnumSet.of(Role.BUYER), users.findById(user.getId()).orElseThrow().getRoles());
    }

    @Test void rolesAreWrittenAndReadThroughTheMappingAndEachChangeEndsOldLogins() throws Exception {
        User user = account();
        String before = bearer(user.getEmail());

        User loaded = users.findById(user.getId()).orElseThrow();
        loaded.grantRole(Role.MERCHANT);
        // A detached entity: the merge must add one row and keep the existing one.
        users.saveAndFlush(loaded);
        assertEquals(List.of("BUYER", "MERCHANT"), roles(user.getId()));
        assertAccepted(before, false);

        String asSeller = bearer(user.getEmail());
        mvc.perform(get("/seller").header("Authorization", asSeller)).andExpect(status().is3xxRedirection());
        mvc.perform(get("/buyer").header("Authorization", asSeller)).andExpect(status().isOk());
        mvc.perform(get("/buyer/seller-application").header("Authorization", asSeller)).andExpect(status().isForbidden());

        jdbc.update("DELETE FROM identity_user_roles WHERE user_id=? AND role_name='MERCHANT'", user.getId());
        assertAccepted(asSeller, false);
        mvc.perform(get("/seller").header("Authorization", bearer(user.getEmail()))).andExpect(status().isForbidden());
    }

    @Test void savingAnUnchangedAccountRewritesNoRoleRow() {
        User user = account();
        int version = version(user.getId());
        users.saveAndFlush(users.findById(user.getId()).orElseThrow());
        assertEquals(version, version(user.getId()));
    }

    @Test void theAccountPageLoadsEveryAccountsRoles() {
        User first = account();
        User second = account();
        var page = users.findAll(PageRequest.of(0, 2, Sort.by(Sort.Direction.DESC, "id"))).getContent();
        assertEquals(List.of(second.getId(), first.getId()), page.stream().map(User::getId).toList());
        assertTrue(page.stream().allMatch(User::isBuyerOnly));
    }

    @Test void adminWithdrawsTheSellerRoleOverTheApiAndTheProfileIsReset() throws Exception {
        Person admin = admin();
        Person seller = seller();
        String sellerToken = bearer(seller.email());

        mvc.perform(put("/api/admin/users/{id}/roles", seller.id()).header("Authorization", bearer(admin.email()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"roles\":[\"BUYER\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roles.length()").value(1))
                .andExpect(jsonPath("$.roles[0]").value("BUYER"));

        assertEquals(List.of("BUYER"), roles(seller.id()));
        assertEquals("REJECTED", text("SELECT status FROM seller_profile WHERE id=?", seller.id()));
        assertAccepted(sellerToken, false);
    }

    @Test void adminCannotAssignAdminOrSellerOrTouchAdminAccounts() throws Exception {
        Person admin = admin();
        Person other = admin();
        Person buyer = buyer();
        String token = bearer(admin.email());
        for (String body : List.of("{\"roles\":[\"BUYER\",\"ADMIN\"]}", "{\"roles\":[\"BUYER\",\"MERCHANT\"]}",
                "{\"roles\":[\"MERCHANT\"]}")) {
            mvc.perform(put("/api/admin/users/{id}/roles", buyer.id()).header("Authorization", token)
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        assertEquals(List.of("BUYER"), roles(buyer.id()));
        mvc.perform(put("/api/admin/users/{id}/roles", other.id()).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"roles\":[\"BUYER\"]}")).andExpect(status().isConflict());
        mvc.perform(post("/api/admin/users/{id}/signout", other.id()).header("Authorization", token))
                .andExpect(status().isConflict());
        assertEquals(List.of("ADMIN"), roles(other.id()));
    }

    @Test void adminForcesSignOutOfOneAccountOnly() throws Exception {
        Person admin = admin();
        Person target = buyer();
        Person bystander = buyer();
        String first = bearer(target.email());
        String second = bearer(target.email());
        String untouched = bearer(bystander.email());

        mvc.perform(post("/api/admin/users/{id}/signout", target.id()).header("Authorization", bearer(admin.email())))
                .andExpect(status().isOk());

        assertAccepted(first, false);
        assertAccepted(second, false);
        assertAccepted(untouched, true);
        assertAccepted(bearer(target.email()), true);

        String again = bearer(target.email());
        mvc.perform(form(admin, "/admin/users/{id}/signout", target.id())).andExpect(status().is3xxRedirection());
        assertAccepted(again, false);
    }

    @Test void signingOutEverywhereEndsEveryLoginOfTheCallerOnly() throws Exception {
        User user = account();
        User other = account();
        String thisDevice = bearer(user.getEmail());
        String otherDevice = bearer(user.getEmail());
        String untouched = bearer(other.getEmail());

        mvc.perform(post("/api/auth/logout-all").header("Authorization", thisDevice)).andExpect(status().isOk());

        assertAccepted(thisDevice, false);
        assertAccepted(otherDevice, false);
        assertAccepted(untouched, true);
        assertAccepted(bearer(user.getEmail()), true);
    }

    @Test void theAccountPagesOfferTheNewControls() throws Exception {
        Person admin = admin();
        Person seller = seller();
        String html = page(admin, "/admin");
        assertTrue(html.contains("action=\"/signout-all\""));
        // Newest accounts may sit past the first page of a shared test database, so ask for the page holding this one.
        long before = jdbc.queryForObject("SELECT COUNT(*) FROM identity_users WHERE id<?", Long.class, seller.id());
        html = page(admin, "/admin?page=" + before / AdminService.DEFAULT_SIZE);
        assertTrue(html.contains("action=\"/admin/users/" + seller.id() + "/roles\""));
        assertTrue(html.contains("action=\"/admin/users/" + seller.id() + "/signout\""));
        assertTrue(html.contains("Buyer, Merchant"));
        assertFalse(html.contains("/admin/users/" + admin.id() + "/signout"));

        String sellerAccount = page(seller, "/buyer");
        assertTrue(sellerAccount.contains("action=\"/signout-all\""));
        assertFalse(sellerAccount.contains("/buyer/seller-application"));
        assertTrue(sellerAccount.contains("/seller/books"));
        String buyerAccount = page(buyer(), "/buyer");
        assertTrue(buyerAccount.contains("/buyer/seller-application"));
        assertFalse(buyerAccount.contains("/seller/books"));
        // Only merchants see "Sales" links, once per navigation layout (desktop dropdown and mobile section).
        assertEquals(0, count(buyerAccount, "href=\"/seller/orders\""));
        assertEquals(2, count(sellerAccount, "href=\"/seller/orders\""));
    }

    private static int count(String text, String part) {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    @Test void accountViewsListRolesInAFixedOrder() {
        Person admin = admin();
        Person seller = seller();
        run(admin, () -> assertEquals(List.of("BUYER", "MERCHANT"),
                accounts.changeRoles(seller.id(), Set.of(Role.MERCHANT, Role.BUYER)).roles()));
    }
}
