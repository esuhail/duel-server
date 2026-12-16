package io.github.esuhail.duel.referee.judge;

import io.github.esuhail.duel.game.puzzle.Memory;
import java.util.List;

/**
 * Memory Sequence: the client sends its full input for each level. A correct
 * level raises the score; the first mistake ends the player's round.
 *
 * Timing check: a level can't be answered before its sequence has finished
 * playing. Playback alone for levels 2..L takes sum(l * flashMs(l)), so a
 * claim of level L earlier than (most of) that is impossible.
 */
public final class MemoryJudge extends Judge {
    public static final long DURATION_MS = 60_000;
    /** Allow for the client starting playback slightly early relative to our clock. */
    static final double PLAYBACK_TOLERANCE = 0.8;

    private final List<String> sequence;
    private int level = Memory.START_LENGTH;
    private int best;

    public MemoryJudge(long seed) {
        super(DURATION_MS);
        this.sequence = Memory.create(seed);
    }

    public Verdict submit(List<String> colors, long elapsedMs) {
        if (finished) return Verdict.reject("finished");
        if (late(elapsedMs)) return Verdict.reject("late");
        int n = colors.size();
        if (n == 0 || n > level) return Verdict.reject("wrong_length");
        if (elapsedMs < minPlaybackMs(level) * PLAYBACK_TOLERANCE) return Verdict.reject("too_fast");
        // The client stops at the first wrong press, so a mistake arrives as a
        // correct prefix plus one wrong color. Anything else is malformed.
        if (!colors.subList(0, n - 1).equals(sequence.subList(0, n - 1))) return Verdict.reject("bad_input");
        if (!colors.get(n - 1).equals(sequence.get(n - 1))) {
            finished = true; // a mistake ends the round; the best level so far stands
            return Verdict.OK;
        }
        if (n < level) return Verdict.reject("incomplete");
        best = level;
        level++;
        if (level > Memory.MAX_LENGTH) finished = true;
        return Verdict.OK;
    }

    /** Total playback time for levels START_LENGTH..upTo, using the client's flash speed. */
    static long minPlaybackMs(int upTo) {
        long total = 0;
        for (int l = Memory.START_LENGTH; l <= upTo; l++) total += (long) l * flashMs(l);
        return total;
    }

    /** Same as flashMs() in memory/puzzle.ts. */
    static int flashMs(int length) {
        return Math.max(280, 550 - length * 20);
    }

    @Override
    public int score() {
        return best;
    }
}
