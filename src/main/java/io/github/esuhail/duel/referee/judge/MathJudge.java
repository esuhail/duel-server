package io.github.esuhail.duel.referee.judge;

import io.github.esuhail.duel.game.puzzle.QuickMath;
import java.util.List;

/**
 * Quick Math: the client sends each answer as it's solved; the server checks it
 * against the puzzle it regenerated from the seed. Score = problems solved.
 *
 * The client only submits an answer once it's correct, so a wrong value means a
 * modified client or a bug: it is rejected and doesn't count.
 */
public final class MathJudge extends Judge {
    public static final long DURATION_MS = 30_000;
    /** Reading "47 + 38" and typing 2 digits takes a human well over this. */
    public static final long MIN_MS_PER_PROBLEM = 300;

    private final List<QuickMath.Problem> problems;
    private int solved;

    public MathJudge(long seed) {
        super(DURATION_MS);
        this.problems = QuickMath.create(seed);
    }

    public Verdict submit(int value, long elapsedMs) {
        if (finished) return Verdict.reject("finished");
        if (late(elapsedMs)) return Verdict.reject("late");
        if (elapsedMs < 0) return Verdict.reject("early");
        if (value != problems.get(solved).answer()) return Verdict.reject("wrong_answer");
        if (tooFast(solved + 1, elapsedMs, MIN_MS_PER_PROBLEM)) return Verdict.reject("too_fast");
        solved++;
        if (solved == problems.size()) finished = true;
        return Verdict.OK;
    }

    @Override
    public int score() {
        return solved;
    }
}
