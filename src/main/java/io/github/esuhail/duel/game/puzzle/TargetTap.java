package io.github.esuhail.duel.game.puzzle;

import io.github.esuhail.duel.game.Rng;
import java.util.ArrayList;
import java.util.List;

/** Port of src/games/targets/puzzle.ts. */
public final class TargetTap {
    public static final int TARGET_COUNT = 15;
    public static final int TIME_LIMIT_MS = 30_000;
    public static final int MISSING_PENALTY_MS = 1000;

    /** Percent of the play area, 10..90. */
    public record Point(int x, int y) {}

    private TargetTap() {}

    public static List<Point> create(long seed) {
        Rng rng = new Rng(seed);
        List<Point> points = new ArrayList<>(TARGET_COUNT);
        while (points.size() < TARGET_COUNT) {
            Point p = new Point(rng.nextInt(10, 90), rng.nextInt(10, 90));
            if (!points.isEmpty()) {
                Point prev = points.get(points.size() - 1);
                int dx = p.x - prev.x, dy = p.y - prev.y;
                // TS uses Math.hypot(dx, dy) < 25. With integer inputs that equals
                // dx²+dy² < 625 exactly (checked for the whole 0..80 range), and the
                // integer form can't hit floating-point rounding differences.
                if (dx * dx + dy * dy < 625) continue;
            }
            points.add(p);
        }
        return List.copyOf(points);
    }

    public static int timeoutScore(int hit) {
        return TIME_LIMIT_MS + (TARGET_COUNT - hit) * MISSING_PENALTY_MS;
    }
}
