package io.github.esuhail.duel.rating;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class EloTest {
    @Test
    void evenMatchMovesHalfOfK() {
        assertEquals(0.5, Elo.expected(1000, 1000), 1e-9);
        assertEquals(16, Elo.change(1000, 1000));
    }

    @Test
    void fourHundredPointGapIsTenToOne() {
        assertEquals(10.0 / 11.0, Elo.expected(1400, 1000), 1e-9);
        assertEquals(3, Elo.change(1400, 1000), "favourite gains little");
        assertEquals(29, Elo.change(1000, 1400), "upset pays a lot");
    }

    @Test
    void expectationsSumToOne() {
        for (int d = -800; d <= 800; d += 50) {
            assertEquals(1.0, Elo.expected(1000 + d, 1000) + Elo.expected(1000, 1000 + d), 1e-9);
        }
    }

    @Test
    void changeIsAlwaysPositiveAndAtMostK() {
        for (int d = -2000; d <= 2000; d += 100) {
            int c = Elo.change(1000 + d, 1000);
            assertTrue(c >= 1 && c <= Elo.K, "change " + c);
        }
    }
}
