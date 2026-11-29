package com.example.EPustok.identity;

import com.example.EPustok.support.PostgresIT;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import static org.junit.jupiter.api.Assertions.*;

/** The production limiter on real PostgreSQL: limits, expiry, concurrency, sharing, privacy and bounded size. */
class AuthRateLimiterIT extends PostgresIT {

    @Autowired AuthRateLimiter limiter;
    @Autowired PostgresRateLimitStore store;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Value("${JWT_SECRET}") String secret;

    @BeforeEach void emptyTable() {
        jdbc.update("delete from identity_rate_limits");
    }

    /** A second application instance, or this one after a restart: nothing shared but the database. */
    private AuthRateLimiter anotherInstance() {
        return new AuthRateLimiter(new PostgresRateLimitStore(jdbc, transactions, 100_000), secret);
    }

    private static String email() {
        return UUID.randomUUID() + "@example.com";
    }

    private void fail(String ip, String email, int times) {
        for (int i = 0; i < times; i++) assertTrue(limiter.tryLogin(ip, email).isPresent());
    }

    private boolean blocked(String ip, String email) {
        var attempt = limiter.tryLogin(ip, email);
        attempt.ifPresent(limiter::release);
        return attempt.isEmpty();
    }

    /** As if this long had passed: moves every window into the past. */
    private void elapse(Duration time) {
        jdbc.update("update identity_rate_limits set window_started_at = window_started_at - ? * interval '1 second'",
                time.toSeconds());
    }

    private long rows() {
        return jdbc.queryForObject("select count(*) from identity_rate_limits", Long.class);
    }

    private long attempts() {
        return jdbc.queryForObject("select coalesce(sum(attempts),0) from identity_rate_limits", Long.class);
    }

    @Test void pairAccountAndAddressLimitsApply() {
        String victim = email();
        fail("1.1.1.1", victim, AuthRateLimiter.ACCOUNT_IP_MAX_FAILURES);
        assertTrue(blocked("1.1.1.1", victim));
        assertTrue(blocked("1.1.1.1", "  " + victim.toUpperCase() + " "));
        assertFalse(blocked("2.2.2.2", victim), "one stranger does not lock the account");

        for (int address = 2; address <= 10; address++) fail("10.0.0." + address, victim, 5);
        assertTrue(blocked("9.9.9.9", victim), "50 failures lock the account everywhere");

        for (int i = 0; i < AuthRateLimiter.IP_MAX_FAILURES; i++) fail("3.3.3.3", email(), 1);
        assertTrue(blocked("3.3.3.3", email()));
        assertFalse(blocked("4.4.4.4", email()));
    }

    /** Accounts are found case-insensitively in PostgreSQL, which also equates dotless i and long s with I and S. */
    @Test void dotlessAndLongSSpellingsShareCountersWithThePlainAddress() {
        String plain = "sis." + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        String dotless = "sıs" + plain.substring(3);
        String longS = "ſis" + plain.substring(3);
        fail("1.1.1.1", plain, AuthRateLimiter.ACCOUNT_IP_MAX_FAILURES);
        assertTrue(blocked("1.1.1.1", dotless));
        assertTrue(blocked("1.1.1.1", longS));
        assertTrue(blocked("1.1.1.1", plain));
    }

    @Test void aRefusedAttemptIsCountedOnNoCounter() {
        String victim = email();
        fail("1.1.1.1", victim, 5);
        long counted = attempts();
        for (int i = 0; i < 30; i++) assertTrue(limiter.tryLogin("1.1.1.1", victim).isEmpty());
        assertEquals(counted, attempts());
        assertEquals(3, rows());
    }

    @Test void successGivesTheAttemptBackAndClearsThatAddressForTheAccount() {
        String user = email();
        fail("1.1.1.1", user, 4);
        var attempt = limiter.tryLogin("1.1.1.1", user).orElseThrow();
        limiter.loginSucceeded(attempt, "1.1.1.1", user);
        // The account and address counters keep the four failures; the pair counter is gone.
        assertEquals(2, rows());
        assertEquals(8, attempts());
        fail("1.1.1.1", user, 5);
        assertTrue(blocked("1.1.1.1", user));
    }

    @Test void successfulSignInsLeaveNothingBehind() {
        String user = email();
        for (int i = 0; i < 60; i++) {
            limiter.loginSucceeded(limiter.tryLogin("1.1.1.1", user).orElseThrow(), "1.1.1.1", user);
        }
        assertEquals(0, rows());
    }

    @Test void signUpsAreLimitedPerAddressAndAReleaseCountsOnce() {
        var released = limiter.trySignup("6.6.6.6").orElseThrow();
        limiter.release(released);
        limiter.release(released);
        assertEquals(0, rows());
        for (int i = 0; i < AuthRateLimiter.SIGNUP_IP_MAX; i++) assertTrue(limiter.trySignup("6.6.6.6").isPresent());
        assertTrue(limiter.trySignup("6.6.6.6").isEmpty());
        assertTrue(limiter.trySignup("7.7.7.7").isPresent());
        assertFalse(blocked("6.6.6.6", email()));
    }

    @Test void aBlockLastsForTheWindowAndNoLonger() {
        String user = email();
        fail("1.1.1.1", user, 5);
        elapse(Duration.ofMinutes(14));
        assertTrue(blocked("1.1.1.1", user));
        elapse(Duration.ofMinutes(1));
        assertFalse(blocked("1.1.1.1", user));
        fail("1.1.1.1", user, 5);
        assertTrue(blocked("1.1.1.1", user));
    }

    @Test void releasingFromAnEarlierWindowLeavesTheNewOneAlone() {
        String user = email();
        var old = limiter.tryLogin("1.1.1.1", user).orElseThrow();
        elapse(Duration.ofMinutes(16));
        fail("1.1.1.1", user, 5);
        limiter.release(old);
        assertEquals(15, attempts());
        assertTrue(blocked("1.1.1.1", user));
    }

    @Test void countersAreSharedBetweenInstancesAndSurviveARestart() {
        String user = email();
        fail("1.1.1.1", user, 3);
        AuthRateLimiter other = anotherInstance();
        assertTrue(other.tryLogin("1.1.1.1", user).isPresent());
        var fifth = other.tryLogin("1.1.1.1", user).orElseThrow();
        assertTrue(limiter.tryLogin("1.1.1.1", user).isEmpty());
        assertTrue(anotherInstance().tryLogin("1.1.1.1", user).isEmpty());
        // A reservation can be settled by the instance that made it, and the others see it.
        other.release(fifth);
        assertTrue(limiter.tryLogin("1.1.1.1", user).isPresent());
    }

    @Test void neitherEmailsNorAddressesAreStored() {
        limiter.tryLogin("203.0.113.99", "private.person@example.com");
        limiter.trySignup("203.0.113.99");
        var rows = jdbc.queryForList("select identity_rate_limits::text from identity_rate_limits", String.class);
        assertEquals(4, rows.size());
        for (String row : rows) {
            assertFalse(row.contains("private.person") || row.contains("@") || row.contains("203.0.113.99"), row);
        }
        assertTrue(jdbc.queryForList("select key_hash from identity_rate_limits", String.class).stream()
                .allMatch(key -> key.matches("[0-9a-f]{64}")));
    }

    @Test void parallelGuessesAcrossInstancesCannotExceedTheLimit() throws Exception {
        List<AuthRateLimiter> instances = List.of(limiter, anotherInstance(), anotherInstance());
        int threads = 24;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < 15; round++) {
                String user = email();
                String ip = "10.1.0." + round;
                List<Callable<Boolean>> guesses = new ArrayList<>();
                var start = new CountDownLatch(1);
                for (int i = 0; i < threads; i++) {
                    AuthRateLimiter instance = instances.get(i % instances.size());
                    guesses.add(() -> {
                        start.await();
                        return instance.tryLogin(ip, user).isPresent();
                    });
                }
                assertEquals(AuthRateLimiter.ACCOUNT_IP_MAX_FAILURES, allowed(pool, start, guesses), "round " + round);
            }
            // The three keys of every round were counted together: exactly five on each.
            assertEquals(15 * 3, rows());
            assertEquals(15 * 3 * 5, attempts());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void overlappingKeysNeverDeadlockAndReleasesBalanceExactly() throws Exception {
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        String[] users = {email(), email(), email()};
        String[] addresses = {"10.2.0.1", "10.2.0.2", "10.2.0.3"};
        try {
            var start = new CountDownLatch(1);
            List<Callable<Boolean>> attempts = new ArrayList<>();
            for (int i = 0; i < 400; i++) {
                String user = users[i % 3];
                String ip = addresses[(i / 3) % 3];
                boolean succeed = i % 2 == 0;
                attempts.add(() -> {
                    start.await();
                    var attempt = limiter.tryLogin(ip, user);
                    if (attempt.isEmpty()) return false;
                    // Every reservation is given back, one half as a success and one half as a plain release.
                    if (succeed) limiter.loginSucceeded(attempt.get(), ip, user);
                    else limiter.release(attempt.get());
                    if (Math.random() < 0.1) store.cleanUp(AuthRateLimiter.WINDOW, 100_000);
                    return true;
                });
            }
            assertTrue(allowed(pool, start, attempts) > 0);
            assertEquals(0, rows(), "nothing stays counted when every reservation was returned");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void parallelSignUpsAreCappedExactly() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            var start = new CountDownLatch(1);
            List<Callable<Boolean>> signups = new ArrayList<>();
            for (int i = 0; i < 80; i++) {
                signups.add(() -> {
                    start.await();
                    return limiter.trySignup("10.3.0.1").isPresent();
                });
            }
            assertEquals(AuthRateLimiter.SIGNUP_IP_MAX, allowed(pool, start, signups));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void cleanupRemovesOnlyExpiredCounters() {
        fail("1.1.1.1", email(), 1);
        elapse(Duration.ofMinutes(16));
        String live = email();
        fail("2.2.2.2", live, 5);
        assertEquals(6, rows());

        store.cleanUp();

        assertEquals(3, rows());
        assertTrue(blocked("2.2.2.2", live));
    }

    @Test void aboveTheCapTheLeastUsedCountersGoFirst() {
        String victim = email();
        fail("1.1.1.1", victim, 5);
        for (int i = 0; i < 60; i++) fail("10.4.0." + i, email(), 1);
        assertEquals(183, rows());

        store.cleanUp(AuthRateLimiter.WINDOW, 100);

        assertEquals(90, rows(), "back under the cap, with a tenth of it to spare");
        assertTrue(blocked("1.1.1.1", victim), "a counter that is blocking survives a flood");
    }

    private static int allowed(ExecutorService pool, CountDownLatch start, List<Callable<Boolean>> calls)
            throws Exception {
        List<Future<Boolean>> results = calls.stream().map(pool::submit).toList();
        start.countDown();
        int allowed = 0;
        // Any deadlock or refused connection surfaces here as an exception.
        for (var result : results) if (result.get(60, TimeUnit.SECONDS)) allowed++;
        return allowed;
    }
}
