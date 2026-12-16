package io.github.esuhail.duel.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Property checks; exact cross-language values live in CrossLanguageVectorsTest. */
class RngTest {
    @Test
    void sameSeedSameSequence() {
        Rng a = new Rng(42), b = new Rng(42);
        for (int i = 0; i < 1000; i++) assertEquals(a.next(), b.next());
    }

    @Test
    void seedUsesOnlyLow32Bits() {
        assertEquals(new Rng(5).next(), new Rng(5L + (1L << 32)).next());
    }

    @Test
    void floatsInUnitIntervalAndRoughlyUniform() {
        Rng r = new Rng(7);
        int[] buckets = new int[10];
        for (int i = 0; i < 100_000; i++) {
            double x = r.next();
            assertTrue(x >= 0 && x < 1);
            buckets[(int) (x * 10)]++;
        }
        for (int b : buckets) assertTrue(Math.abs(b - 10_000) < 500, "bucket " + b);
    }

    @Test
    void nextIntIsInclusive() {
        Rng r = new Rng(9);
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) seen.add(r.nextInt(3, 6));
        assertEquals(Set.of(3, 4, 5, 6), seen);
    }

    @Test
    void shuffleIsPermutationAndLeavesInputAlone() {
        List<String> items = List.of("a", "b", "c", "d", "e");
        List<String> s = new Rng(5).shuffle(items);
        assertEquals(new Rng(5).shuffle(items), s);
        assertEquals(Set.copyOf(items), Set.copyOf(s));
        assertEquals(List.of("a", "b", "c", "d", "e"), items);
    }

    @Test
    void hashIsUnsigned32Bit() {
        assertEquals(0x811c9dc5L, Rng.hashString(""));
        assertNotEquals(Rng.deriveSeed(1L, "round", 1, 0), Rng.deriveSeed(1L, "round", 1, 1));
    }

    @Test
    void deriveSeedRejectsFloats() {
        // 1.5 would print as "1.5" in both languages, but 1.0 prints "1" in JS and "1.0" in Java.
        assertThrows(IllegalArgumentException.class, () -> Rng.deriveSeed(1.0, "x"));
    }
}
