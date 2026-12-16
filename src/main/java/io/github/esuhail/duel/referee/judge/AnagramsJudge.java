package io.github.esuhail.duel.referee.judge;

import io.github.esuhail.duel.game.puzzle.Anagrams;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Anagrams: each word is checked against the letters and dictionary, like judge() in the TS game. */
public final class AnagramsJudge extends Judge {
    public static final long DURATION_MS = 60_000;
    public static final long MIN_MS_PER_WORD = 350;

    private final Anagrams.Puzzle puzzle;
    private final Set<String> found = new HashSet<>();
    private int points;

    public AnagramsJudge(long seed) {
        super(DURATION_MS);
        this.puzzle = Anagrams.create(seed);
    }

    public Verdict submit(String rawWord, long elapsedMs) {
        if (late(elapsedMs)) return Verdict.reject("late");
        if (elapsedMs < 0) return Verdict.reject("early");
        String word = rawWord.toLowerCase(Locale.ROOT);
        // Same order of checks as the client, so both show the same reason.
        if (word.length() < Anagrams.MIN_LEN) return Verdict.reject("short");
        if (!Anagrams.canSpell(word, puzzle.letters())) return Verdict.reject("letters");
        if (found.contains(word)) return Verdict.reject("used");
        if (!Anagrams.DICT.contains(word)) return Verdict.reject("unknown");
        if (tooFast(found.size() + 1, elapsedMs, MIN_MS_PER_WORD)) return Verdict.reject("too_fast");
        found.add(word);
        points += Anagrams.POINTS.get(word.length());
        return Verdict.OK;
    }

    @Override
    public int score() {
        return points;
    }
}
