package com.example.EPustok.identity;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Counters in identity_rate_limits, so every instance enforces the same limits and a restart forgets nothing. Time is
 * the database's, so instances with different clocks agree.
 *
 * <p>Each operation is one short transaction of its own. Rows are always locked in key order, which rules out
 * deadlocks between concurrent attempts, and the upsert holds the row lock while it compares the count with the limit.
 */
@Component
class PostgresRateLimitStore implements RateLimitStore {
    private static final int TIMEOUT_SECONDS = 5;
    /** Counts one attempt; returns no row, and changes nothing, when the current window is full. */
    private static final String COUNT_ATTEMPT = """
            insert into identity_rate_limits as l (key_hash, attempts, window_started_at) values (?, 1, now())
            on conflict (key_hash) do update set
              attempts = case when l.window_started_at <= now() - ? * interval '1 millisecond'
                              then 1 else l.attempts + 1 end,
              window_started_at = case when l.window_started_at <= now() - ? * interval '1 millisecond'
                              then excluded.window_started_at else l.window_started_at end
            where l.window_started_at <= now() - ? * interval '1 millisecond' or l.attempts < ?
            returning window_started_at""";
    /** SKIP LOCKED: cleanup never waits for, or deadlocks with, an attempt in progress. */
    private static final String DELETE_EXPIRED = """
            delete from identity_rate_limits where key_hash in (
              select key_hash from identity_rate_limits where window_started_at <= now() - ? * interval '1 millisecond'
              for update skip locked)""";
    /** Lowest counts and oldest windows go first, so counters that are close to blocking survive a flood. */
    private static final String DELETE_LEAST_IMPORTANT = """
            delete from identity_rate_limits where key_hash in (
              select key_hash from identity_rate_limits order by attempts, window_started_at limit ?
              for update skip locked)""";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final int maxRows;

    PostgresRateLimitStore(JdbcTemplate jdbc, PlatformTransactionManager transactions,
            @Value("${identity.rate-limit.max-rows:100000}") int maxRows) {
        if (maxRows < 1) throw new IllegalArgumentException("identity.rate-limit.max-rows must be at least 1");
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.transaction.setTimeout(TIMEOUT_SECONDS);
        this.maxRows = maxRows;
    }

    @Override
    public Optional<List<Slot>> reserve(List<Rule> rules, Duration window) {
        List<Rule> ordered = rules.stream().sorted(Comparator.comparing(Rule::key)).toList();
        long millis = window.toMillis();
        return transaction.execute(status -> {
            List<Slot> slots = new ArrayList<>(ordered.size());
            for (Rule rule : ordered) {
                List<Timestamp> started = jdbc.query(COUNT_ATTEMPT, (row, number) -> row.getTimestamp(1),
                        rule.key(), millis, millis, millis, rule.limit());
                if (started.isEmpty()) {
                    // A refused attempt is not counted anywhere.
                    status.setRollbackOnly();
                    return Optional.<List<Slot>>empty();
                }
                slots.add(new Slot(rule.key(), started.get(0).toInstant()));
            }
            return Optional.of(List.copyOf(slots));
        });
    }

    @Override
    public void release(List<Slot> slots, String clearKey) {
        // A null value marks the counter to remove; TreeMap gives the common locking order.
        Map<String, Slot> work = new TreeMap<>();
        slots.forEach(slot -> work.put(slot.key(), slot));
        if (clearKey != null) work.put(clearKey, null);
        transaction.executeWithoutResult(status -> work.forEach((key, slot) -> {
            if (slot == null) {
                jdbc.update("delete from identity_rate_limits where key_hash = ?", key);
            } else {
                giveBack(slot);
            }
        }));
    }

    private void giveBack(Slot slot) {
        Timestamp window = Timestamp.from(slot.windowStart());
        // Locked first, so a concurrent attempt cannot be lost between reading the count and writing it.
        List<Integer> count = jdbc.queryForList(
                "select attempts from identity_rate_limits where key_hash = ? and window_started_at = ? for update",
                Integer.class, slot.key(), window);
        if (count.isEmpty()) return;
        if (count.get(0) <= 1) {
            jdbc.update("delete from identity_rate_limits where key_hash = ?", slot.key());
        } else {
            jdbc.update("update identity_rate_limits set attempts = attempts - 1 where key_hash = ?", slot.key());
        }
    }

    /**
     * Removes counters whose window has passed. If more than the cap remain, removes the excess and a further tenth of
     * the cap. The cap therefore holds between runs, apart from what arrives within one interval.
     */
    @Scheduled(fixedDelayString = "${identity.rate-limit.cleanup-interval:PT1M}")
    void cleanUp() {
        cleanUp(AuthRateLimiter.WINDOW, maxRows);
    }

    void cleanUp(Duration window, int cap) {
        transaction.executeWithoutResult(status -> {
            jdbc.update(DELETE_EXPIRED, window.toMillis());
            long rows = rows();
            if (rows > cap) jdbc.update(DELETE_LEAST_IMPORTANT, rows - cap + cap / 10);
        });
    }

    long rows() {
        return jdbc.queryForObject("select count(*) from identity_rate_limits", Long.class);
    }
}
