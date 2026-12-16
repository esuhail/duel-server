package io.github.esuhail.duel.identity;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding-window limit: at most {@code max} events per key in any
 * {@code window}. Used per client IP on guest-account creation, which is the
 * one endpoint that writes to the database without a token.
 *
 * In memory, so it resets on restart and isn't shared between instances; both
 * fine for one server (multiple instances are out of scope for v1).
 */
public class RateLimiter {
    private final int max;
    private final Duration window;
    private final Clock clock;
    private final Map<String, Deque<Instant>> hits = new ConcurrentHashMap<>();

    public RateLimiter(int max, Duration window, Clock clock) {
        this.max = max;
        this.window = window;
        this.clock = clock;
    }

    /** Records an attempt; returns false if it's over the limit. */
    public boolean tryAcquire(String key) {
        Instant now = clock.instant();
        Deque<Instant> q = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && !q.peekFirst().isAfter(now.minus(window))) q.pollFirst();
            if (q.size() >= max) return false;
            q.addLast(now);
            return true;
        }
    }

    /** Drop keys with no recent hits so the map doesn't grow forever. Call periodically. */
    public void evictIdle() {
        Instant cutoff = clock.instant().minus(window);
        hits.entrySet().removeIf(e -> {
            synchronized (e.getValue()) {
                return e.getValue().isEmpty() || !e.getValue().peekLast().isAfter(cutoff);
            }
        });
    }
}
