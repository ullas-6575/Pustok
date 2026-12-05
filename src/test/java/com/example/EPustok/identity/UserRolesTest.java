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
        user.grantRole(Role.MERCHANT);
        user.grantRole(Role.MERCHANT);
        assertEquals(EnumSet.of(Role.BUYER, Role.MERCHANT), user.getRoles());
        assertTrue(user.hasRole(Role.MERCHANT));
        assertTrue(user.hasRole(Role.BUYER));
        assertFalse(user.hasRole(Role.ADMIN));
        assertFalse(user.isBuyerOnly());
        user.revokeRole(Role.MERCHANT);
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
        user.grantRole(Role.MERCHANT);
        assertEquals(List.of("ROLE_BUYER", "ROLE_MERCHANT"),
                new AccountPrincipal(user).getAuthorities().stream().map(GrantedAuthority::getAuthority).sorted().toList());
    }
}
