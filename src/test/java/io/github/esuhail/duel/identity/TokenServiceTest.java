package io.github.esuhail.duel.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.esuhail.duel.config.DuelProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class TokenServiceTest {
    static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    static DuelProperties props(String secret) {
        return new DuelProperties(secret, List.of(), 3, List.of("math"), Duration.ZERO, Duration.ZERO,
                Duration.ZERO, Duration.ZERO, Duration.ZERO, Duration.ofMillis(100), 10);
    }

    static TokenService service(String secret, Instant now) {
        return new TokenService(props(secret), Clock.fixed(now, ZoneOffset.UTC));
    }

    final String secret = "x".repeat(40);

    @Test
    void roundTrips() {
        TokenService s = service(secret, T0);
        assertEquals(new TokenService.Identity(42, "ehsan"), s.verify(s.issue(42, "ehsan")).orElseThrow());
    }

    @Test
    void rejectsForgedTamperedAndGarbage() {
        TokenService s = service(secret, T0);
        String forged = service("y".repeat(40), T0).issue(42, "ehsan");
        assertTrue(s.verify(forged).isEmpty(), "signed with another key");
        String token = s.issue(42, "ehsan");
        String[] parts = token.split("\\.");
        String tampered = parts[0] + "." + parts[1].substring(0, parts[1].length() - 2) + "AA." + parts[2];
        assertTrue(s.verify(tampered).isEmpty(), "payload edited");
        assertTrue(s.verify("not.a.jwt").isEmpty());
        assertTrue(s.verify(null).isEmpty());
    }

    @Test
    void rejectsExpired() {
        String token = service(secret, T0).issue(1, "a");
        assertTrue(service(secret, T0.plus(TokenService.LIFETIME).plusSeconds(120)).verify(token).isEmpty());
    }
}
