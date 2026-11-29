package com.example.EPustok.identity;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Stand-in for PostgresRateLimitStore in tests without a database. The production store's behaviour is covered by
 * AuthRateLimiterIT.
 */
class InMemoryRateLimitStore implements RateLimitStore {
    private record Window(int count, Instant start) {}

    private final Clock clock;
    private final Map<String, Window> windows = new HashMap<>();

    InMemoryRateLimitStore() { this(Clock.systemUTC()); }

    InMemoryRateLimitStore(Clock clock) { this.clock = clock; }

    @Override
    public synchronized Optional<List<Slot>> reserve(List<Rule> rules, Duration window) {
        Instant now = clock.instant();
        for (Rule rule : rules) {
            Window current = windows.get(rule.key());
            if (current != null && now.isBefore(current.start().plus(window)) && current.count() >= rule.limit()) {
                return Optional.empty();
            }
        }
        List<Slot> slots = new ArrayList<>();
        for (Rule rule : rules) {
            Window updated = windows.compute(rule.key(), (key, current) ->
                    current == null || !now.isBefore(current.start().plus(window))
                            ? new Window(1, now) : new Window(current.count() + 1, current.start()));
            slots.add(new Slot(rule.key(), updated.start()));
        }
        return Optional.of(slots);
    }

    @Override
    public synchronized void release(List<Slot> slots, String clearKey) {
        for (Slot slot : slots) {
            windows.computeIfPresent(slot.key(), (key, current) -> !current.start().equals(slot.windowStart()) ? current
                    : current.count() <= 1 ? null : new Window(current.count() - 1, current.start()));
        }
        if (clearKey != null) windows.remove(clearKey);
    }

    synchronized void clear() { windows.clear(); }

    synchronized Set<String> keys() { return Set.copyOf(windows.keySet()); }
}
