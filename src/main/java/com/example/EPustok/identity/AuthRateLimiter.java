package com.example.EPustok.identity;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Fixed-window limiter for sign-ins, sign-ups and new listings. Counters are kept by a {@link RateLimitStore} (PostgreSQL), shared
 * by all instances and kept across restarts.
 *
 * <p>An attempt is counted when it is reserved, before the password is checked, so parallel guesses cannot all pass
 * the check before any failure is recorded. Attempts that succeed are released again.
 *
 * <p>Sign-in has three limits: a strict one per (email, IP), a much higher one per email across all addresses (so one
 * stranger cannot lock out an account), and one per IP. Sign-up is limited per IP and counts created accounts too.
 *
 * <p>New books and used-book listings share one limit per account ({@link #listingLimitReached}); each accepted one
 * stays counted until its window ends.
 *
 * <p>Neither addresses, emails nor account ids reach the store: each key is an HMAC under a key derived from JWT_SECRET, so
 * changing that secret starts all counters afresh.
 *
 * <p>Failure behaviour: if an attempt cannot be counted, it is refused with 503 (fail closed; sign-in needs the same
 * database anyway). If a release fails, the attempt stays counted until its window ends, and the request that
 * succeeded still succeeds.
 */
@Component
public class AuthRateLimiter {
    static final int ACCOUNT_IP_MAX_FAILURES = 5;
    static final int ACCOUNT_MAX_FAILURES = 50;
    static final int IP_MAX_FAILURES = 20;
    static final int SIGNUP_IP_MAX = 20;
    static final int LISTING_MAX = 30;
    static final Duration WINDOW = Duration.ofMinutes(15);
    static final String UNAVAILABLE = "Sign-in and sign-up are temporarily unavailable. Try again shortly.";
    static final String LISTING_UNAVAILABLE = "New listings are temporarily unavailable. Try again shortly.";
    static final String CHAT_IMAGE_UNAVAILABLE = "Photo sharing is temporarily unavailable. Try again shortly.";
    static final Duration CHAT_IMAGE_WINDOW = Duration.ofHours(1);
    public static final String LISTING_THROTTLED =
            "You have added too many listings in a short time. Wait 15 minutes and try again.";
    private static final String HMAC = "HmacSHA256";
    private static final Logger log = LoggerFactory.getLogger(AuthRateLimiter.class);

    /** Counters taken by one attempt, so that they can be given back. */
    public static final class Reservation {
        private final List<RateLimitStore.Slot> slots;
        private boolean released;
        private Reservation(List<RateLimitStore.Slot> slots) { this.slots = slots; }
        private synchronized boolean claim() {
            if (released) return false;
            released = true;
            return true;
        }
    }

    private final RateLimitStore store;
    private final SecretKeySpec hashKey;
    private final Duration window;
    private final int pairLimit;
    private final int accountLimit;
    private final int ipLimit;
    private final int signupLimit;

    @Autowired
    AuthRateLimiter(RateLimitStore store, @Value("${JWT_SECRET}") String secret) {
        this(store, secret, WINDOW, ACCOUNT_IP_MAX_FAILURES, ACCOUNT_MAX_FAILURES, IP_MAX_FAILURES, SIGNUP_IP_MAX);
    }

    AuthRateLimiter(RateLimitStore store, String secret, Duration window, int pairLimit, int accountLimit, int ipLimit,
            int signupLimit) {
        this.store = store;
        // Derived, so counter keys, CSRF values and JWT signatures never share a key.
        this.hashKey = new SecretKeySpec(
                hmac(new SecretKeySpec(Base64.getDecoder().decode(secret), HMAC), "pustok-rate-limit-key"), HMAC);
        this.window = window;
        this.pairLimit = pairLimit;
        this.accountLimit = accountLimit;
        this.ipLimit = ipLimit;
        this.signupLimit = signupLimit;
    }

    /**
     * Reserves one sign-in attempt. Empty when any limit is reached; a refused attempt is not counted. A wrong
     * password needs no further call. A correct one must call {@link #loginSucceeded}.
     */
    public Optional<Reservation> tryLogin(String ip, String email) {
        return reserve(List.of(
                new RateLimitStore.Rule(pairKey(ip, email), pairLimit),
                new RateLimitStore.Rule(accountKey(email), accountLimit),
                new RateLimitStore.Rule(loginIpKey(ip), ipLimit)));
    }

    /**
     * Gives the attempt back and clears this address's counter for the account. Earlier failures stay on the
     * per-account and per-IP counters, so a valid account cannot reset the limits used for guessing others.
     */
    public void loginSucceeded(Reservation attempt, String ip, String email) {
        if (attempt.claim()) giveBack(attempt.slots, pairKey(ip, email));
    }

    /** Reserves one sign-up. Release it only when the request neither created an account nor revealed one. */
    public Optional<Reservation> trySignup(String ip) {
        return reserve(List.of(new RateLimitStore.Rule(hash("signup-ip|" + ip), signupLimit)));
    }

    /**
     * Counts one new listing (a seller's book or a used-book listing) for this account. True, counting nothing, when
     * the account already added {@value #LISTING_MAX} in the current window. Fails closed with 503 like the others.
     */
    public boolean listingLimitReached(long userId) {
        return reserve(List.of(new RateLimitStore.Rule(hash("listing|" + userId), LISTING_MAX)), LISTING_UNAVAILABLE)
                .isEmpty();
    }

    /**
     * Counts one photo sent in a chat for this account and conversation. True, counting nothing, when the account already
     * sent {@code maxPerHour} in the current hour. Attempts are counted before the file is checked, so refused uploads count
     * too. Fails closed with 503.
     */
    public boolean chatImageLimitReached(long userId, long conversationId, int maxPerHour) {
        return reserve(List.of(new RateLimitStore.Rule(hash("chat-image|" + userId + "|" + conversationId), maxPerHour)),
                CHAT_IMAGE_WINDOW, CHAT_IMAGE_UNAVAILABLE).isEmpty();
    }

    /** Gives back a reservation, once. Counters whose window has since restarted are left alone. */
    public void release(Reservation reservation) {
        if (reservation.claim()) giveBack(reservation.slots, null);
    }

    /**
     * Client address used as the IP key. Behind a reverse proxy this is the proxy address unless
     * server.forward-headers-strategy (SERVER_FORWARD_HEADERS_STRATEGY) is configured.
     */
    public static String clientIp(HttpServletRequest request) {
        String address = request.getRemoteAddr();
        return address == null ? "unknown" : address;
    }

    static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private Optional<Reservation> reserve(List<RateLimitStore.Rule> rules) {
        return reserve(rules, UNAVAILABLE);
    }

    private Optional<Reservation> reserve(List<RateLimitStore.Rule> rules, String unavailable) {
        return reserve(rules, window, unavailable);
    }

    private Optional<Reservation> reserve(List<RateLimitStore.Rule> rules, Duration window, String unavailable) {
        try {
            return store.reserve(rules, window).map(Reservation::new);
        } catch (DataAccessException | TransactionException ex) {
            // The exception type only: a driver message could quote parameters.
            log.error("Rate limit counters are unavailable; refusing the attempt ({})", ex.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, unavailable, ex);
        }
    }

    private void giveBack(List<RateLimitStore.Slot> slots, String clearKey) {
        try {
            store.release(slots, clearKey);
        } catch (DataAccessException | TransactionException ex) {
            log.warn("Could not release a rate limit reservation; it stays counted ({})", ex.getClass().getSimpleName());
        }
    }

    private String pairKey(String ip, String email) { return hash("login-pair|" + ip + "|" + foldEmail(email)); }
    private String accountKey(String email) { return hash("login-account|" + foldEmail(email)); }

    /**
     * Case folding for counter keys, the same way the account lookup folds (PostgreSQL upper()). That lookup also equates
     * the dotless i (U+0131) and long s (U+017F) with I and S, so every spelling of one account shares its counters.
     */
    static String foldEmail(String email) {
        return email == null ? "" : email.trim().toUpperCase(Locale.ROOT);
    }
    private String loginIpKey(String ip) { return hash("login-ip|" + ip); }

    private String hash(String key) {
        return HexFormat.of().formatHex(hmac(hashKey, key));
    }

    private static byte[] hmac(SecretKeySpec key, String value) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(key);
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
