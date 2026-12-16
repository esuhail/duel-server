package io.github.esuhail.duel.referee.judge;

import io.github.esuhail.duel.game.puzzle.Reaction;
import java.util.List;

/**
 * Reaction: timing happens on the client (network jitter is bigger than the
 * thing being measured), so the server can't verify it exactly. What it can do:
 *
 * 1. Reject physically impossible times. Human visual reaction is ~150-250 ms;
 *    anything under 100 ms is anticipation or a modified client.
 * 2. Check the claim against its own clock: the three green flashes come after
 *    the seeded delays, so the result can't arrive before
 *    sum(delays) + sum(reaction times) has passed since the server's startAt.
 *
 * Honest limit: a cheater can still report a fake-but-human 180 ms. That's
 * documented in the README rather than hidden.
 */
public final class ReactionJudge extends Judge {
    public static final long DURATION_MS = 20_000;
    public static final int MIN_HUMAN_MS = 100;
    /** Anything slower is a miss, which the client records as this many ms. */
    public static final int MAX_MS = Reaction.MISS_AFTER_MS;
    /** Worse than any valid result, so a player who never answers loses the round. */
    public static final int NO_RESULT_SCORE = 9_999;
    /** Clock skew + render delay between our startAt and the client's. */
    static final long CLOCK_TOLERANCE_MS = 300;

    private final Reaction.Puzzle puzzle;
    private Integer score;

    public ReactionJudge(long seed) {
        super(DURATION_MS);
        this.puzzle = Reaction.create(seed);
    }

    public Verdict submit(List<Integer> timesMs, long elapsedMs) {
        if (finished) return Verdict.reject("finished");
        if (late(elapsedMs)) return Verdict.reject("late");
        if (timesMs.size() != Reaction.ATTEMPTS) return Verdict.reject("wrong_count");
        long sum = 0;
        for (int t : timesMs) {
            if (t < MIN_HUMAN_MS) return Verdict.reject("impossible_reaction");
            if (t > MAX_MS) return Verdict.reject("out_of_range");
            sum += t;
        }
        long delays = puzzle.delaysMs().stream().mapToLong(Integer::longValue).sum();
        if (elapsedMs + CLOCK_TOLERANCE_MS < delays + sum) return Verdict.reject("too_early");
        score = (int) Math.round((double) sum / timesMs.size());
        finished = true;
        return Verdict.OK;
    }

    @Override
    public int score() {
        return score == null ? NO_RESULT_SCORE : score;
    }
}
