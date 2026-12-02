package com.example.EPustok.identity;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Fixed-window counters behind {@link AuthRateLimiter}. Keys are opaque hashes. */
interface RateLimitStore {
    /** One counter an attempt needs, and the most it may hold within a window. */
    record Rule(String key, int limit) {}

    /** One counter an attempt took, identified by the window it was counted in. */
    record Slot(String key, Instant windowStart) {}

    /**
     * Atomically counts one attempt on every rule's key, or on none of them when any key is at its limit. A counter
     * whose window has passed starts again.
     */
    Optional<List<Slot>> reserve(List<Rule> rules, Duration window);

    /**
     * Atomically gives back the slots, leaving counters whose window has since restarted alone, and removes the
     * counter of {@code clearKey} entirely when it is not null.
     */
    void release(List<Slot> slots, String clearKey);
}
