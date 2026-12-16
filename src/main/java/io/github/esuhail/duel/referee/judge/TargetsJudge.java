package io.github.esuhail.duel.referee.judge;

import io.github.esuhail.duel.game.puzzle.TargetTap;
import java.util.List;

/**
 * Target Tap: the client sends the time of every hit (ms since play began).
 * Score = time of the last hit if all were hit, else the TS timeout score.
 *
 * Checks: hits strictly increase; no two hits closer than a human can move
 * and tap ({@link #MIN_GAP_MS}); and the last hit isn't later than the time
 * that has actually passed on the server's clock.
 */
public final class TargetsJudge extends Judge {
    public static final long DURATION_MS = TargetTap.TIME_LIMIT_MS;
    /** Moving to a target at least 25% of the screen away and tapping takes a human longer than this. */
    public static final int MIN_GAP_MS = 120;
    static final long CLOCK_TOLERANCE_MS = 300;

    private Integer score;

    public TargetsJudge(long seed) {
        super(DURATION_MS);
        TargetTap.create(seed); // positions don't affect the score; generated to fail fast on a bad seed
    }

    public Verdict submit(List<Integer> hitsMs, long elapsedMs) {
        if (finished) return Verdict.reject("finished");
        if (late(elapsedMs)) return Verdict.reject("late");
        if (hitsMs.isEmpty() || hitsMs.size() > TargetTap.TARGET_COUNT) return Verdict.reject("wrong_count");
        int prev = 0;
        for (int t : hitsMs) {
            if (t - prev < MIN_GAP_MS) return Verdict.reject("impossible_tap");
            prev = t;
        }
        if (prev > DURATION_MS) return Verdict.reject("out_of_range");
        if (prev > elapsedMs + CLOCK_TOLERANCE_MS) return Verdict.reject("too_early");
        score = hitsMs.size() == TargetTap.TARGET_COUNT ? prev : TargetTap.timeoutScore(hitsMs.size());
        finished = true;
        return Verdict.OK;
    }

    @Override
    public int score() {
        return score == null ? TargetTap.timeoutScore(0) : score;
    }
}
