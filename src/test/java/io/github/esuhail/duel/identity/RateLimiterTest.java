package io.github.esuhail.duel.identity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class RateLimiterTest {
    static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void allowsUpToMaxPerWindowPerKey() {
        RateLimiter r = new RateLimiter(2, Duration.ofMinutes(1), Clock.fixed(T0, ZoneOffset.UTC));
        assertTrue(r.tryAcquire("1.2.3.4"));
        assertTrue(r.tryAcquire("1.2.3.4"));
        assertFalse(r.tryAcquire("1.2.3.4"));
        assertTrue(r.tryAcquire("5.6.7.8"), "keys are independent");
    }

    @Test
    void windowSlides() {
        Instant[] now = {T0};
        Clock clock = new Clock() {
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId z) { return this; }
            public Instant instant() { return now[0]; }
        };
        RateLimiter r = new RateLimiter(1, Duration.ofMinutes(1), clock);
        assertTrue(r.tryAcquire("ip"));
        now[0] = T0.plusSeconds(59);
        assertFalse(r.tryAcquire("ip"));
        now[0] = T0.plusSeconds(61);
        assertTrue(r.tryAcquire("ip"));
        r.evictIdle();
    }
}
