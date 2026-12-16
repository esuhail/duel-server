package io.github.esuhail.duel.game.puzzle;

import io.github.esuhail.duel.game.Rng;
import java.util.ArrayList;
import java.util.List;

/** Port of src/games/reaction/puzzle.ts. */
public final class Reaction {
    public static final int ATTEMPTS = 3;
    public static final int PENALTY_MS = 1000;
    public static final int MISS_AFTER_MS = 1500;

    /** Wait before each green flash; identical for both players. */
    public record Puzzle(List<Integer> delaysMs) {}

    private Reaction() {}

    public static Puzzle create(long seed) {
        Rng rng = new Rng(seed);
        List<Integer> delays = new ArrayList<>(ATTEMPTS);
        for (int i = 0; i < ATTEMPTS; i++) delays.add(rng.nextInt(1200, 3500));
        return new Puzzle(List.copyOf(delays));
    }
}
