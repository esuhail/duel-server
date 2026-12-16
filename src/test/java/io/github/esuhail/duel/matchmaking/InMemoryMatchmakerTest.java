package io.github.esuhail.duel.matchmaking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.esuhail.duel.matchmaking.Matchmaker.Pair;
import io.github.esuhail.duel.matchmaking.Matchmaker.Ticket;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class InMemoryMatchmakerTest {
    static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    static Ticket t(long id, int rating, int joinedSecondsAfterT0) {
        return new Ticket(id, rating, T0.plusSeconds(joinedSecondsAfterT0));
    }

    @Test
    void windowGrowsFrom100To400Over30Seconds() {
        assertEquals(100, InMemoryMatchmaker.window(Duration.ZERO));
        assertEquals(250, InMemoryMatchmaker.window(Duration.ofSeconds(15)));
        assertEquals(400, InMemoryMatchmaker.window(Duration.ofSeconds(30)));
        assertEquals(400, InMemoryMatchmaker.window(Duration.ofMinutes(5)));
    }

    @Test
    void closeRatingsPairImmediately() {
        InMemoryMatchmaker m = new InMemoryMatchmaker();
        m.join(t(1, 1000, 0));
        m.join(t(2, 1080, 0));
        List<Pair> pairs = m.tick(T0);
        assertEquals(1, pairs.size());
        assertEquals(0, m.size());
    }

    @Test
    void distantRatingsWaitUntilBothWindowsAreWide() {
        InMemoryMatchmaker m = new InMemoryMatchmaker();
        m.join(t(1, 1000, 0));
        m.join(t(2, 1300, 0));
        assertTrue(m.tick(T0.plusSeconds(10)).isEmpty()); // window ~200
        assertEquals(1, m.tick(T0.plusSeconds(20)).size()); // window ~300
    }

    @Test
    void newcomerIsProtectedByOwnNarrowWindow() {
        InMemoryMatchmaker m = new InMemoryMatchmaker();
        m.join(t(1, 1000, 0)); // has waited 30 s: window 400
        m.join(t(2, 1350, 30)); // just joined: window 100
        assertTrue(m.tick(T0.plusSeconds(30)).isEmpty());
    }

    @Test
    void longestWaitingPicksClosestRating() {
        InMemoryMatchmaker m = new InMemoryMatchmaker();
        m.join(t(1, 1000, 0));
        m.join(t(2, 1090, 1));
        m.join(t(3, 1010, 2));
        Pair p = m.tick(T0.plusSeconds(2)).get(0);
        assertEquals(1, p.a().playerId());
        assertEquals(3, p.b().playerId());
        assertEquals(1, m.size(), "player 2 keeps waiting");
    }

    @Test
    void rejoiningKeepsOriginalWaitTime() {
        InMemoryMatchmaker m = new InMemoryMatchmaker();
        m.join(t(1, 1000, 0));
        m.join(t(2, 1200, 0));
        m.join(t(1, 1000, 25)); // e.g. a double-clicked Ranked button
        // Both have waited 25 s (window ~350); had the rejoin reset player 1, it would be 100.
        assertEquals(1, m.tick(T0.plusSeconds(25)).size());
    }

    @Test
    void leaveRemovesTicket() {
        InMemoryMatchmaker m = new InMemoryMatchmaker();
        m.join(t(1, 1000, 0));
        m.join(t(2, 1000, 0));
        assertTrue(m.leave(2));
        assertFalse(m.leave(2));
        assertTrue(m.tick(T0).isEmpty());
    }

    @Test
    void manyPlayersAllGetPairedOnce() {
        InMemoryMatchmaker m = new InMemoryMatchmaker();
        for (int i = 0; i < 1000; i++) m.join(t(i, 1000 + (i % 50), 0));
        List<Pair> pairs = m.tick(T0);
        assertEquals(500, pairs.size());
        assertEquals(1000, pairs.stream().flatMap(p -> java.util.stream.Stream.of(p.a(), p.b()))
                .map(Ticket::playerId).distinct().count());
    }
}
