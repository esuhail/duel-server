package io.github.esuhail.duel.referee.judge;

/**
 * Scores one player's round from their raw inputs, so the client never reports
 * its own score.
 *
 * Every method takes {@code elapsedMs}: server time since the round's
 * {@code startAt}, measured when the input arrived. The server's clock, not the
 * client's, is what the plausibility checks trust.
 *
 * Judges are plain objects with no locking: each one is owned by a single match
 * actor, which calls it from one thread at a time.
 */
public abstract class Judge {
    /** Extra time after the round's duration for inputs still in flight. */
    public static final long LATE_GRACE_MS = 1500;

    public record Verdict(boolean accepted, String reason) {
        public static final Verdict OK = new Verdict(true, null);

        public static Verdict reject(String reason) {
            return new Verdict(false, reason);
        }
    }

    protected final long durationMs;
    protected boolean finished;

    protected Judge(long durationMs) {
        this.durationMs = durationMs;
    }

    /** True once this player can't change their score any more (done early, or a mistake ended it). */
    public boolean finished() {
        return finished;
    }

    /** The score if the round ended right now. Valid at any time. */
    public abstract int score();

    public long durationMs() {
        return durationMs;
    }

    protected boolean late(long elapsedMs) {
        return elapsedMs > durationMs + LATE_GRACE_MS;
    }

    /**
     * Rate cap that tolerates network jitter: TCP can deliver two honest inputs
     * back to back, so instead of a per-gap minimum we cap the running total at
     * one input per {@code minMsEach} on average, plus a little slack.
     */
    protected static boolean tooFast(int countAfter, long elapsedMs, long minMsEach) {
        return countAfter > elapsedMs / minMsEach + 2;
    }
}
