package com.example.EPustok.identity;

import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;

import static org.junit.jupiter.api.Assertions.*;

/** Role rules on the account entity, and the authorities built from them. */
class UserRolesTest {
    private final User user = new User("Reader", "reader@example.com", "hash");

    @Test void aNewAccountIsAPlainBuyer() {
        assertEquals(EnumSet.of(Role.BUYER), user.getRoles());
        assertTrue(user.isBuyerOnly());
    }

    @Test void grantingASecondRoleKeepsTheFirstAndIsIdempotent() {
        user.grantRole(Role.SELLER);
        user.grantRole(Role.SELLER);
        assertEquals(EnumSet.of(Role.BUYER, Role.SELLER), user.getRoles());
        assertTrue(user.hasRole(Role.SELLER));
        assertTrue(user.hasRole(Role.BUYER));
        assertFalse(user.hasRole(Role.ADMIN));
        assertFalse(user.isBuyerOnly());
        user.revokeRole(Role.SELLER);
        assertTrue(user.isBuyerOnly());
    }

    @Test void replacingRolesLeavesExactlyThoseRoles() {
        user.replaceRoles(EnumSet.of(Role.ADMIN));
        assertEquals(EnumSet.of(Role.ADMIN), user.getRoles());
        assertFalse(user.isBuyerOnly());
    }

    @Test void theRoleSetCannotBeChangedFromOutside() {
        assertThrows(UnsupportedOperationException.class, () -> user.getRoles().add(Role.ADMIN));
    }

    @Test void everyRoleBecomesAnAuthority() {
        user.grantRole(Role.SELLER);
        assertEquals(List.of("ROLE_BUYER", "ROLE_SELLER"),
                new AccountPrincipal(user).getAuthorities().stream().map(GrantedAuthority::getAuthority).sorted().toList());
    }
}
