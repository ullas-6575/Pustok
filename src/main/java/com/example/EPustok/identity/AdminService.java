package com.example.EPustok.identity;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@PreAuthorize("hasRole('ADMIN')")
public class AdminService {
    static final int DEFAULT_SIZE = 50;
    static final int MAX_SIZE = 100;
    static final int MAX_PAGE = 10_000;

    private final UserRepository users;
    private final JdbcTemplate jdbc;

    public AdminService(UserRepository users, JdbcTemplate jdbc) {
        this.users = users;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly=true)
    public List<AccountView> accounts(int page, int size) {
        if (page < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page");
        int safePage = Math.min(page, MAX_PAGE);
        int safeSize = Math.max(1, Math.min(MAX_SIZE, size));
        return users.findAll(PageRequest.of(safePage, safeSize, Sort.by("id"))).map(AdminService::view).getContent();
    }

    /**
     * Sets the roles of a non-admin account to the requested set. BUYER always stays, MERCHANT can only be removed here
     * (it is granted by approving a merchant application) and ADMIN is never assigned by the application. Any change
     * raises the account's token version in the database (V21), which ends its existing logins.
     */
    @Transactional
    public AccountView changeRoles(long id, Set<Role> wanted) {
        User user = changeable(id);
        // An empty form value binds to null; it names no role.
        Set<Role> requested = wanted.stream().filter(Objects::nonNull)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(Role.class)));
        if (requested.contains(Role.ADMIN)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Admin accounts require controlled provisioning");
        if (!requested.contains(Role.BUYER)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Every account keeps the buyer role");
        if (requested.contains(Role.MERCHANT) && !user.hasRole(Role.MERCHANT)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use merchant application approval");
        if (user.getRoles().equals(requested)) return view(user);
        boolean demotingMerchant = user.hasRole(Role.MERCHANT) && !requested.contains(Role.MERCHANT);
        user.replaceRoles(requested);
        if (demotingMerchant) {
            // Without this the seller profile stays APPROVED and the account is stuck: MarketService.apply only accepts REJECTED.
            jdbc.update("update seller_profile set status = 'REJECTED', version = version + 1 where id = ? and status = 'APPROVED'", id);
            jdbc.update("update marketplace_resell_listings set status = 'CLOSED' where user_id = ? and listing_type = 'RESELL' and status = 'AVAILABLE'", id);
        }
        return view(users.save(user));
    }

    /** Ends every login of a non-admin account: all its tokens and chat connections stop being accepted. */
    @Transactional
    public AccountView signOutEverywhere(long id) {
        User user = changeable(id);
        jdbc.update("update identity_users set token_version = token_version + 1 where id = ?", id);
        return view(user);
    }

    /**
     * Disabling takes effect on the next request, because JwtFilter loads the account on every call
     * and rejects disabled users. The database also raises the account's token version on disable and on
     * role change (V17 and V21 triggers), so tokens issued earlier are not revived by enabling the account again.
     */
    @Transactional
    public AccountView setEnabled(long id, boolean enabled) {
        User user = changeable(id);
        user.setEnabled(enabled);
        return view(users.save(user));
    }

    /** The account, if the application may change it: admin accounts are managed outside it. */
    private User changeable(long id) {
        User user = users.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        if (user.hasRole(Role.ADMIN)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Admin accounts cannot be changed here");
        return user;
    }

    private static AccountView view(User user) {
        return new AccountView(user.getId(), user.getName(), user.getEmail(),
                user.getRoles().stream().map(Role::name).toList(), user.isEnabled());
    }

    public record AccountView(Long id, String name, String email, List<String> roles, boolean enabled) {
        /** For the account page, for example "Buyer, Merchant". */
        public String rolesLabel() {
            return roles.stream().map(role -> role.charAt(0) + role.substring(1).toLowerCase(Locale.ROOT))
                    .collect(Collectors.joining(", "));
        }
    }
}
