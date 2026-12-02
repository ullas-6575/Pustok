package com.example.EPustok.identity;

import org.springframework.security.core.authority.AuthorityUtils;

/** The authenticated account, including the token version that its JWTs must match. */
public final class AccountPrincipal extends org.springframework.security.core.userdetails.User {
    private static final long serialVersionUID = 1L;

    private final int tokenVersion;

    AccountPrincipal(User account) {
        super(account.getEmail(), account.getPasswordHash(), account.isEnabled(), true, true, true,
                AuthorityUtils.createAuthorityList(
                        account.getRoles().stream().map(role -> "ROLE_" + role.name()).toArray(String[]::new)));
        this.tokenVersion = account.getTokenVersion();
    }

    public int tokenVersion() { return tokenVersion; }

    @Override
    public boolean equals(Object other) { return super.equals(other); }

    @Override
    public int hashCode() { return super.hashCode(); }
}
