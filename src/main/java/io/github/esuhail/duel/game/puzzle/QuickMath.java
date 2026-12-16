package io.github.esuhail.duel.game.puzzle;

import io.github.esuhail.duel.game.Rng;
import java.util.ArrayList;
import java.util.List;

/** Port of src/games/math/puzzle.ts. */
public final class QuickMath {
    public static final int PROBLEM_COUNT = 150;
    // Same symbols as the client sends (note U+2212 minus and U+00D7 times).
    public static final String PLUS = "+";
    public static final String MINUS = "−";
    public static final String TIMES = "×";
    private static final List<String> EASY_OPS = List.of(PLUS, MINUS);
    private static final List<String> ALL_OPS = List.of(PLUS, MINUS, TIMES);
    private static final int[] MAX_BY_LEVEL = {10, 20, 50, 99};

    public record Problem(int a, int b, String op, int answer) {}

    private QuickMath() {}

    public static List<Problem> create(long seed) {
        Rng rng = new Rng(seed);
        List<Problem> out = new ArrayList<>(PROBLEM_COUNT);
        for (int i = 0; i < PROBLEM_COUNT; i++) {
            int level = Math.min(3, i / 8);
            String op = rng.pick(level == 0 ? EASY_OPS : ALL_OPS);
            if (op.equals(TIMES)) {
                int a = rng.nextInt(2, 4 + level * 2);
                int b = rng.nextInt(2, 9);
                out.add(new Problem(a, b, op, a * b));
                continue;
            }
            int max = MAX_BY_LEVEL[level];
            int a = rng.nextInt(1, max);
            int b = rng.nextInt(1, max);
            if (op.equals(MINUS) && b > a) { int t = a; a = b; b = t; }
            out.add(new Problem(a, b, op, op.equals(PLUS) ? a + b : a - b));
        }
        return List.copyOf(out);
    }
}
