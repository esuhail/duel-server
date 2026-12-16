package io.github.esuhail.duel.referee.judge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.esuhail.duel.game.puzzle.Anagrams;
import io.github.esuhail.duel.game.puzzle.Memory;
import io.github.esuhail.duel.game.puzzle.QuickMath;
import io.github.esuhail.duel.game.puzzle.Reaction;
import io.github.esuhail.duel.game.puzzle.TargetTap;
import io.github.esuhail.duel.referee.judge.Judge.Verdict;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Honest play scores correctly; each kind of cheat is rejected. */
class JudgeTest {
    static final long SEED = 12345;

    static void assertRejected(String reason, Verdict v) {
        assertEquals(Verdict.reject(reason), v);
    }

    // ---- Quick Math ----

    @Test
    void mathCountsCorrectAnswers() {
        MathJudge j = new MathJudge(SEED);
        List<QuickMath.Problem> p = QuickMath.create(SEED);
        for (int i = 0; i < 10; i++) assertEquals(Verdict.OK, j.submit(p.get(i).answer(), 1000L * (i + 1)));
        assertEquals(10, j.score());
    }

    @Test
    void mathRejectsWrongAnswerAndTamperedScoreCannotBeSent() {
        MathJudge j = new MathJudge(SEED);
        int answer = QuickMath.create(SEED).get(0).answer();
        assertRejected("wrong_answer", j.submit(answer + 1, 1000));
        assertEquals(0, j.score());
    }

    @Test
    void mathRejectsInhumanSpeed() {
        MathJudge j = new MathJudge(SEED);
        List<QuickMath.Problem> p = QuickMath.create(SEED);
        Verdict last = Verdict.OK;
        int i = 0;
        // A bot answering every 10 ms is cut off after the slack runs out.
        while (last.accepted() && i < 50) last = j.submit(p.get(i).answer(), 10L * ++i);
        assertRejected("too_fast", last);
        assertTrue(j.score() <= 3);
    }

    @Test
    void mathRejectsAnswersAfterTheRound() {
        MathJudge j = new MathJudge(SEED);
        assertRejected("late", j.submit(QuickMath.create(SEED).get(0).answer(), MathJudge.DURATION_MS + Judge.LATE_GRACE_MS + 1));
    }

    // ---- Anagrams ----

    @Test
    void anagramsScoresValidWordsOnce() {
        AnagramsJudge j = new AnagramsJudge(SEED);
        Anagrams.Puzzle p = Anagrams.create(SEED);
        String word = p.answers().get(p.answers().size() - 1);
        assertEquals(Verdict.OK, j.submit(word, 2000));
        assertRejected("used", j.submit(word.toUpperCase(), 3000));
        assertEquals(Anagrams.POINTS.get(word.length()), j.score());
    }

    @Test
    void anagramsRejectsWordsNotFromTheLetters() {
        AnagramsJudge j = new AnagramsJudge(SEED);
        assertRejected("short", j.submit("ab", 1000));
        assertRejected("letters", j.submit("zzzzzz", 1000));
        assertEquals(0, j.score());
    }

    @Test
    void anagramsRejectsDumpingTheWholeAnswerList() {
        AnagramsJudge j = new AnagramsJudge(SEED);
        Anagrams.Puzzle p = Anagrams.create(SEED);
        int accepted = 0;
        for (String w : p.answers()) if (j.submit(w, 500).accepted()) accepted++;
        assertTrue(accepted <= 3, "only the jitter slack gets through: " + accepted);
    }

    // ---- Memory ----

    @Test
    void memoryLevelsUpThenAMistakeEndsTheRound() {
        MemoryJudge j = new MemoryJudge(SEED);
        List<String> seq = Memory.create(SEED);
        assertEquals(Verdict.OK, j.submit(seq.subList(0, 2), 5_000));
        assertEquals(Verdict.OK, j.submit(seq.subList(0, 3), 10_000));
        assertEquals(3, j.score());
        List<String> wrong = new ArrayList<>(seq.subList(0, 2));
        wrong.add(other(seq.get(2)));
        assertEquals(Verdict.OK, j.submit(wrong, 15_000));
        assertTrue(j.finished());
        assertEquals(3, j.score());
        assertRejected("finished", j.submit(seq.subList(0, 4), 20_000));
    }

    @Test
    void memoryRejectsAnswersBeforePlaybackCouldFinish() {
        MemoryJudge j = new MemoryJudge(SEED);
        assertRejected("too_fast", j.submit(Memory.create(SEED).subList(0, 2), 50));
    }

    @Test
    void memoryRejectsSkippingLevels() {
        MemoryJudge j = new MemoryJudge(SEED);
        assertRejected("wrong_length", j.submit(Memory.create(SEED).subList(0, 10), 59_000));
    }

    // ---- Reaction ----

    @Test
    void reactionAveragesHumanTimes() {
        ReactionJudge j = new ReactionJudge(SEED);
        assertEquals(Verdict.OK, j.submit(List.of(200, 250, 301), 15_000));
        assertEquals(250, j.score());
        assertTrue(j.finished());
    }

    @Test
    void reactionRejectsImpossibleTimes() {
        ReactionJudge j = new ReactionJudge(SEED);
        assertRejected("impossible_reaction", j.submit(List.of(50, 200, 200), 15_000));
        assertEquals(ReactionJudge.NO_RESULT_SCORE, j.score(), "a rejected result scores as no result");
    }

    @Test
    void reactionRejectsResultsThatArriveBeforeTheFlashesCouldHappen() {
        ReactionJudge j = new ReactionJudge(SEED);
        long delays = Reaction.create(SEED).delaysMs().stream().mapToLong(Integer::longValue).sum();
        assertRejected("too_early", j.submit(List.of(200, 200, 200), delays - 1000));
    }

    // ---- Target Tap ----

    @Test
    void targetsScoresLastHitWhenAllHit() {
        TargetsJudge j = new TargetsJudge(SEED);
        List<Integer> hits = new ArrayList<>();
        for (int i = 1; i <= TargetTap.TARGET_COUNT; i++) hits.add(i * 500);
        assertEquals(Verdict.OK, j.submit(hits, 8_000));
        assertEquals(7_500, j.score());
    }

    @Test
    void targetsPartialRunGetsTimeoutScore() {
        TargetsJudge j = new TargetsJudge(SEED);
        assertEquals(Verdict.OK, j.submit(List.of(400, 900, 1500), 31_000));
        assertEquals(TargetTap.timeoutScore(3), j.score());
    }

    @Test
    void targetsRejectsInhumanTapsAndFutureTimes() {
        assertRejected("impossible_tap", new TargetsJudge(SEED).submit(List.of(300, 310, 900), 5_000));
        assertRejected("too_early", new TargetsJudge(SEED).submit(List.of(1000, 2000, 9000), 4_000));
        assertEquals(TargetTap.timeoutScore(0), new TargetsJudge(SEED).score());
    }

    private static String other(String color) {
        return Memory.COLORS.stream().filter(c -> !c.equals(color)).findFirst().orElseThrow();
    }
}
