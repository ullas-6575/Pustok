package com.example.EPustok.identity;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

/**
 * Which counters an attempt takes, how they are named and what happens when the store fails. The same limits on the
 * real database, including concurrency, are in AuthRateLimiterIT.
 */
class AuthRateLimiterTest {
    static final String SECRET = Base64.getEncoder().encodeToString(new byte[32]);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    private final InMemoryRateLimitStore store = new InMemoryRateLimitStore(clock);
    private final AuthRateLimiter limiter = new AuthRateLimiter(store, SECRET, Duration.ofMinutes(15), 5, 12, 20, 3);

    /** A failed attempt is simply a reservation that is never given back. */
    private void fail(String ip, String email, int times) {
        for (int i = 0; i < times; i++) assertTrue(limiter.tryLogin(ip, email).isPresent());
    }

    private boolean blocked(String ip, String email) {
        var attempt = limiter.tryLogin(ip, email);
        attempt.ifPresent(limiter::release);
        return attempt.isEmpty();
    }

    @Test void productionLimitsAreUnchanged() {
        assertEquals(5, AuthRateLimiter.ACCOUNT_IP_MAX_FAILURES);
        assertEquals(50, AuthRateLimiter.ACCOUNT_MAX_FAILURES);
        assertEquals(20, AuthRateLimiter.IP_MAX_FAILURES);
        assertEquals(20, AuthRateLimiter.SIGNUP_IP_MAX);
        assertEquals(Duration.ofMinutes(15), AuthRateLimiter.WINDOW);
    }

    @Test void newListingsAreLimitedPerAccountAndPerWindow() {
        for (int i = 0; i < AuthRateLimiter.LISTING_MAX; i++) assertFalse(limiter.listingLimitReached(7), "listing " + i);
        assertTrue(limiter.listingLimitReached(7));
        assertFalse(limiter.listingLimitReached(8));
        // Listing counters are separate from sign-in and sign-up.
        assertTrue(limiter.trySignup("1.1.1.1").isPresent());
        clock.advance(Duration.ofMinutes(15));
        assertFalse(limiter.listingLimitReached(7));
    }

    @Test void oneAddressIsBlockedForOneAccountAfterFiveFailures() {
        fail("1.1.1.1", "a@example.com", 4);
        assertFalse(blocked("1.1.1.1", "a@example.com"));
        fail("1.1.1.1", "a@example.com", 1);
        assertTrue(blocked("1.1.1.1", "a@example.com"));
        assertFalse(blocked("1.1.1.1", "b@example.com"));
    }

    @Test void accountCapStillStopsGuessingFromManyAddresses() {
        fail("1.1.1.1", "a@example.com", 5);
        fail("2.2.2.2", "a@example.com", 5);
        fail("3.3.3.3", "a@example.com", 2);
        assertTrue(blocked("4.4.4.4", "a@example.com"));
        assertFalse(blocked("4.4.4.4", "b@example.com"));
    }

    @Test void emailIsNormalizedBeforeCounting() {
        fail("1.1.1.1", "  Mixed@Example.COM ", 5);
        assertTrue(blocked("1.1.1.1", "mixed@example.com"));
    }

    @Test void storeKeysAreKeyedHashesThatDependOnTheSecret() throws Exception {
        fail("1.1.1.1", "a@example.com", 1);
        limiter.trySignup("1.1.1.1").orElseThrow();
        var keys = store.keys();
        assertEquals(4, keys.size());
        assertTrue(keys.stream().allMatch(key -> key.matches("[0-9a-f]{64}")), keys.toString());
        String unkeyed = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest("signup-ip|1.1.1.1".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertFalse(keys.contains(unkeyed));

        byte[] other = new byte[32];
        other[0] = 1;
        var otherStore = new InMemoryRateLimitStore(clock);
        var otherLimiter = new AuthRateLimiter(otherStore, Base64.getEncoder().encodeToString(other),
                Duration.ofMinutes(15), 5, 12, 20, 3);
        otherLimiter.tryLogin("1.1.1.1", "a@example.com");
        otherLimiter.trySignup("1.1.1.1");
        assertTrue(java.util.Collections.disjoint(keys, otherStore.keys()));
    }

    @Test void successClearsThatAddressCounterForTheAccount() {
        fail("1.1.1.1", "a@example.com", 4);
        var attempt = limiter.tryLogin("1.1.1.1", "a@example.com").orElseThrow();
        limiter.loginSucceeded(attempt, "1.1.1.1", "a@example.com");
        fail("1.1.1.1", "a@example.com", 5);
        assertTrue(blocked("1.1.1.1", "a@example.com"));
    }

    @Test void successfulSignInsAreNotCounted() {
        for (int i = 0; i < 100; i++) {
            var attempt = limiter.tryLogin("1.1.1.1", "a@example.com").orElseThrow();
            limiter.loginSucceeded(attempt, "1.1.1.1", "a@example.com");
        }
        assertEquals(0, store.keys().size());
    }

    @Test void blockExpiresWhenWindowPasses() {
        fail("1.1.1.1", "a@example.com", 5);
        clock.advance(Duration.ofMinutes(14));
        assertTrue(blocked("1.1.1.1", "a@example.com"));
        clock.advance(Duration.ofMinutes(1));
        assertFalse(blocked("1.1.1.1", "a@example.com"));
    }

    @Test void signupCountsEveryKeptReservationAndIsSeparateFromLogin() {
        var released = limiter.trySignup("6.6.6.6").orElseThrow();
        limiter.release(released);
        limiter.release(released); // a second release changes nothing
        for (int i = 0; i < 3; i++) assertTrue(limiter.trySignup("6.6.6.6").isPresent());
        assertTrue(limiter.trySignup("6.6.6.6").isEmpty());
        assertFalse(blocked("6.6.6.6", "a@example.com"));
        assertTrue(limiter.trySignup("7.7.7.7").isPresent());
    }

    @Test void aReservationIsGivenBackOnlyOnce() {
        RateLimitStore mocked = mock(RateLimitStore.class);
        when(mocked.reserve(anyList(), any())).thenReturn(Optional.of(List.of()));
        var limiterOnMock = new AuthRateLimiter(mocked, SECRET);
        var attempt = limiterOnMock.tryLogin("1.1.1.1", "a@example.com").orElseThrow();
        limiterOnMock.loginSucceeded(attempt, "1.1.1.1", "a@example.com");
        limiterOnMock.release(attempt);
        verify(mocked, times(1)).release(anyList(), any());
    }

    @Test void anAttemptThatCannotBeCountedIsRefused() {
        for (RuntimeException failure : List.of(new DataAccessResourceFailureException("down"),
                new CannotCreateTransactionException("no connection"))) {
            RateLimitStore broken = mock(RateLimitStore.class);
            when(broken.reserve(anyList(), any())).thenThrow(failure);
            var failing = new AuthRateLimiter(broken, SECRET);
            for (org.junit.jupiter.api.function.Executable attempt : List.<org.junit.jupiter.api.function.Executable>of(
                    () -> failing.tryLogin("1.1.1.1", "a@example.com"), () -> failing.trySignup("1.1.1.1"))) {
                var refused = assertThrows(ResponseStatusException.class, attempt);
                assertEquals(HttpStatus.SERVICE_UNAVAILABLE, refused.getStatusCode());
            }
        }
    }

    @Test void aFailedReleaseDoesNotFailTheRequest() {
        RateLimitStore flaky = mock(RateLimitStore.class);
        when(flaky.reserve(anyList(), any())).thenReturn(Optional.of(List.of()));
        doThrow(new DataAccessResourceFailureException("down")).when(flaky).release(anyList(), any());
        var failing = new AuthRateLimiter(flaky, SECRET);
        var login = failing.tryLogin("1.1.1.1", "a@example.com").orElseThrow();
        assertDoesNotThrow(() -> failing.loginSucceeded(login, "1.1.1.1", "a@example.com"));
        var signup = failing.trySignup("1.1.1.1").orElseThrow();
        assertDoesNotThrow(() -> failing.release(signup));
        verify(flaky).release(anyList(), isNull());
    }

    /** Fixed-instant clock that tests advance explicitly. */
    static final class MutableClock extends Clock {
        private Instant now;
        MutableClock(Instant start) { now = start; }
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
