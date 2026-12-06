package com.example.EPustok.identity;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AdminServiceTest {
    private final UserRepository users = mock(UserRepository.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AdminService admin = new AdminService(users, jdbc);

    private User account(long id, Role first, Role... rest) {
        User user = new User("Person", "person@example.com", "hash");
        user.replaceRoles(EnumSet.of(first, rest));
        when(users.findById(id)).thenReturn(Optional.of(user));
        when(users.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));
        return user;
    }

    private void assertRefused(HttpStatus status, String reason, Runnable action) {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, action::run);
        assertEquals(status, ex.getStatusCode());
        assertEquals(reason, ex.getReason());
        verify(users, never()).save(any(User.class));
        verifyNoInteractions(jdbc);
    }

    @Test void demotingApprovedSellerResetsSellerProfileSoTheyCanReapply() {
        User seller = account(7L, Role.BUYER, Role.MERCHANT);

        var view = admin.changeRoles(7L, Set.of(Role.BUYER));

        assertEquals(EnumSet.of(Role.BUYER), seller.getRoles());
        assertEquals(java.util.List.of("BUYER"), view.roles());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sql.capture(), eq(7L));
        assertTrue(sql.getAllValues().stream().anyMatch(query -> query.contains("seller_profile") && query.contains("'REJECTED'")));
        assertTrue(sql.getAllValues().stream().anyMatch(query -> query.contains("marketplace_resell_listings") && query.contains("'CLOSED'")));
    }

    @Test void sellerRoleIsOnlyGrantedByApproval() {
        User buyer = account(7L, Role.BUYER);
        assertRefused(HttpStatus.BAD_REQUEST, "Use merchant application approval",
                () -> admin.changeRoles(7L, Set.of(Role.BUYER, Role.MERCHANT)));
        assertEquals(EnumSet.of(Role.BUYER), buyer.getRoles());
    }

    @Test void adminRoleCannotBeAssigned() {
        account(7L, Role.BUYER);
        for (Set<Role> requested : java.util.List.of(Set.of(Role.ADMIN), Set.of(Role.BUYER, Role.ADMIN))) {
            assertRefused(HttpStatus.BAD_REQUEST, "Admin accounts require controlled provisioning",
                    () -> admin.changeRoles(7L, requested));
        }
    }

    @Test void theBuyerRoleCannotBeRemoved() {
        account(7L, Role.BUYER, Role.MERCHANT);
        for (Set<Role> requested : java.util.List.<Set<Role>>of(Set.of(), Set.of(Role.MERCHANT))) {
            assertRefused(HttpStatus.BAD_REQUEST, "Every account keeps the buyer role",
                    () -> admin.changeRoles(7L, requested));
        }
    }

    @Test void anEmptyFormValueNamesNoRole() {
        account(8L, Role.BUYER);
        var wanted = new java.util.HashSet<Role>(java.util.Arrays.asList(Role.BUYER, null));
        assertEquals(java.util.List.of("BUYER"), admin.changeRoles(8L, wanted).roles());
        verify(users, never()).save(any(User.class));
    }

    @Test void requestingTheCurrentRolesChangesNothing() {
        account(7L, Role.BUYER, Role.MERCHANT);
        account(8L, Role.BUYER);
        admin.changeRoles(7L, Set.of(Role.BUYER, Role.MERCHANT));
        admin.changeRoles(8L, Set.of(Role.BUYER));
        verify(users, never()).save(any(User.class));
        verifyNoInteractions(jdbc);
    }

    @Test void adminAccountsCannotBeDisabledSignedOutOrChangedHere() {
        account(1L, Role.ADMIN);
        String reason = "Admin accounts cannot be changed here";
        assertRefused(HttpStatus.CONFLICT, reason, () -> admin.setEnabled(1L, false));
        assertRefused(HttpStatus.CONFLICT, reason, () -> admin.changeRoles(1L, Set.of(Role.BUYER)));
        assertRefused(HttpStatus.CONFLICT, reason, () -> admin.signOutEverywhere(1L));
    }

    @Test void forcedSignOutRaisesTheTokenVersionOfThatAccountOnly() {
        account(5L, Role.BUYER);
        admin.signOutEverywhere(5L);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq(5L));
        assertTrue(sql.getValue().contains("token_version = token_version + 1"));
        assertTrue(sql.getValue().contains("where id = ?"));
    }

    @Test void forcedSignOutOfAnUnknownAccountIsNotFound() {
        assertRefused(HttpStatus.NOT_FOUND, "User not found", () -> admin.signOutEverywhere(404L));
    }

    @Test void disablingBuyerPersistsFlagWithoutTokenRevocation() {
        User buyer = account(2L, Role.BUYER);

        AdminService.AccountView view = admin.setEnabled(2L, false);

        assertFalse(buyer.isEnabled());
        assertFalse(view.enabled());
        verifyNoInteractions(jdbc);
    }

    @Test void viewListsEveryRoleWithAReadableLabel() {
        account(2L, Role.MERCHANT, Role.BUYER);
        var view = admin.setEnabled(2L, true);
        assertEquals(java.util.List.of("BUYER", "MERCHANT"), view.roles());
        assertEquals("Buyer, Merchant", view.rolesLabel());
    }

    @Test void accountListingClampsSizeAndPage() {
        when(users.findAll(any(Pageable.class))).thenReturn(Page.empty());
        admin.accounts(0, 500);
        admin.accounts(999_999, 0);

        ArgumentCaptor<Pageable> pages = ArgumentCaptor.forClass(Pageable.class);
        verify(users, times(2)).findAll(pages.capture());
        assertEquals(100, pages.getAllValues().get(0).getPageSize());
        assertEquals(AdminService.MAX_PAGE, pages.getAllValues().get(1).getPageNumber());
        assertEquals(1, pages.getAllValues().get(1).getPageSize());
    }

    @Test void negativePageIsRejected() {
        assertThrows(ResponseStatusException.class, () -> admin.accounts(-1, 50));
    }
}
