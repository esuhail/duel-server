package io.github.esuhail.duel.game.puzzle;

import io.github.esuhail.duel.game.Rng;
import java.util.ArrayList;
import java.util.List;

/** Port of src/games/memory/puzzle.ts. */
public final class Memory {
    public static final List<String> COLORS = List.of("red", "blue", "yellow", "green");
    public static final int START_LENGTH = 2;
    public static final int MAX_LENGTH = 30;

    private Memory() {}

    /** One long sequence; level n uses its first n items. */
    public static List<String> create(long seed) {
        Rng rng = new Rng(seed);
        List<String> out = new ArrayList<>(MAX_LENGTH);
        for (int i = 0; i < MAX_LENGTH; i++) out.add(rng.pick(COLORS));
        return List.copyOf(out);
    }
}
