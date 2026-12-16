package io.github.esuhail.duel.match;

import static io.github.esuhail.duel.match.Match.Slot.A;
import static io.github.esuhail.duel.match.Match.Slot.B;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.esuhail.duel.match.Match.Better;
import io.github.esuhail.duel.match.Match.Connection;
import io.github.esuhail.duel.match.Match.EndReason;
import io.github.esuhail.duel.match.Match.Forfeit;
import io.github.esuhail.duel.match.Match.GameRule;
import io.github.esuhail.duel.match.Match.Go;
import io.github.esuhail.duel.match.Match.MatchOverEvent;
import io.github.esuhail.duel.match.Match.MatchState;
import io.github.esuhail.duel.match.Match.Phase;
import io.github.esuhail.duel.match.Match.RoundStart;
import io.github.esuhail.duel.match.Match.Score;
import io.github.esuhail.duel.match.Match.Slot;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MatchTest {
    static final List<GameRule> GAMES = List.of(
            new GameRule("reaction", Better.LOWER),
            new GameRule("math", Better.HIGHER),
            new GameRule("targets", Better.LOWER),
            new GameRule("anagrams", Better.HIGHER),
            new GameRule("memory", Better.HIGHER));
    static final List<String> IDS = GAMES.stream().map(GameRule::id).toList();

    static MatchState fresh() {
        return Match.create(3, 12345, GAMES);
    }

    /** Start the next round, go, and post both scores. */
    static MatchState playRound(MatchState s, int a, int b) {
        RoundStart rs = Match.nextRoundStart(s, 1000);
        s = Match.reduce(s, rs);
        s = Match.reduce(s, new Go());
        s = Match.reduce(s, new Score(A, rs.round(), rs.attempt(), a));
        return Match.reduce(s, new Score(B, rs.round(), rs.attempt(), b));
    }

    /** Scores that make {@code winner} win whatever the current game's direction. */
    static MatchState winRound(MatchState s, Slot winner) {
        String gameId = Match.nextRoundStart(s, 0).gameId();
        Better better = GAMES.stream().filter(g -> g.id().equals(gameId)).findFirst().orElseThrow().better();
        int good = better == Better.HIGHER ? 10 : 5, bad = better == Better.HIGHER ? 5 : 10;
        return winner == A ? playRound(s, good, bad) : playRound(s, bad, good);
    }

    @Test
    void rejectsBadConfig() {
        assertThrows(IllegalArgumentException.class, () -> Match.create(4, 1, GAMES));
        assertThrows(IllegalArgumentException.class, () -> Match.create(3, 1, List.of()));
    }

    @Test
    void firstRoundStartsFromWaiting() {
        RoundStart rs = Match.nextRoundStart(fresh(), 500);
        assertEquals(1, rs.round());
        assertEquals(0, rs.attempt());
        assertEquals(Match.gameForRound(12345, 1, IDS), rs.gameId());
        assertEquals(Match.seedForRound(12345, 1, 0), rs.seed());
        MatchState s = Match.reduce(fresh(), rs);
        assertEquals(Phase.COUNTDOWN, s.phase());
        assertEquals(500, s.current().startAt());
    }

    @Test
    void roundNeedsBothScores() {
        MatchState s = Match.reduce(fresh(), Match.nextRoundStart(fresh(), 0));
        s = Match.reduce(s, new Go());
        s = Match.reduce(s, new Score(A, 1, 0, 7));
        assertEquals(Phase.PLAYING, s.phase());
        assertEquals(7, s.current().scoreA());
        assertNull(s.current().scoreB());
    }

    @Test
    void lowerIsBetterForReactionStyleGames() {
        assertEquals(A, Match.compareScores(Better.LOWER, 180, 240));
        assertEquals(B, Match.compareScores(Better.HIGHER, 3, 9));
        assertNull(Match.compareScores(Better.HIGHER, 4, 4));
    }

    @Test
    void bestOfThreeEndsAtTwoWins() {
        MatchState s = winRound(fresh(), A);
        assertEquals(1, s.winsA());
        assertNull(s.winner());
        s = winRound(s, B);
        s = winRound(s, A);
        assertEquals(A, s.winner());
        assertEquals(EndReason.WINS, s.endReason());
        assertEquals(Phase.ROUND_RESULT, s.phase());
        assertNull(Match.nextRoundStart(s, 0), "no more rounds after a winner");
        s = Match.reduce(s, new MatchOverEvent());
        assertEquals(Phase.MATCH_OVER, s.phase());
    }

    @Test
    void tieReplaysSameRoundWithNewSeedAndSameGame() {
        MatchState s = playRound(fresh(), 5, 5);
        assertNull(s.history().get(0).winner());
        RoundStart replay = Match.nextRoundStart(s, 0);
        assertEquals(1, replay.round());
        assertEquals(1, replay.attempt());
        assertEquals(s.history().get(0).gameId(), replay.gameId());
        assertNotEquals(s.current().seed(), replay.seed());
    }

    @Test
    void staleDuplicateAndWrongRoundScoresAreIgnored() {
        MatchState s = Match.reduce(fresh(), Match.nextRoundStart(fresh(), 0));
        s = Match.reduce(s, new Score(A, 1, 0, 7));
        assertSame(s, Match.reduce(s, new Score(A, 1, 0, 99)), "duplicate");
        assertSame(s, Match.reduce(s, new Score(B, 2, 0, 1)), "wrong round");
        assertSame(s, Match.reduce(s, new Score(B, 1, 1, 1)), "wrong attempt");
        MatchState done = playRound(fresh(), 1, 2);
        assertSame(done, Match.reduce(done, new Score(A, 1, 0, 50)), "after round ended");
    }

    @Test
    void goOnlyFromCountdownAndUnknownGameRejected() {
        MatchState s = fresh();
        assertSame(s, Match.reduce(s, new Go()));
        assertSame(s, Match.reduce(s, new RoundStart(1, 0, "pong", 1, 0)));
    }

    @Test
    void forfeitEndsMatchForOtherPlayer() {
        MatchState s = winRound(fresh(), B);
        s = Match.reduce(s, new Forfeit(B));
        assertEquals(Phase.MATCH_OVER, s.phase());
        assertEquals(A, s.winner());
        assertEquals(EndReason.FORFEIT, s.endReason());
        assertSame(s, Match.reduce(s, new Forfeit(A)), "can't forfeit twice");
    }

    @Test
    void disconnectBlocksNextRoundAndReconnectReplaysInterruptedRound() {
        MatchState s = Match.reduce(fresh(), Match.nextRoundStart(fresh(), 0));
        s = Match.reduce(s, new Go());
        s = Match.reduce(s, new Connection(B, false));
        assertNull(Match.nextRoundStart(s, 0));
        s = Match.reduce(s, new Connection(B, true));
        RoundStart replay = Match.nextRoundStart(s, 0);
        assertEquals(1, replay.round());
        assertEquals(1, replay.attempt());
        s = Match.reduce(s, replay);
        assertEquals(Phase.COUNTDOWN, s.phase());
        assertNull(s.current().scoreA());
    }

    @Test
    void gameOrderCyclesWithoutRepeatsOrBackToBack() {
        for (long seed = 0; seed < 200; seed++) {
            String prev = null;
            for (int cycle = 0; cycle < 3; cycle++) {
                Set<String> seen = new HashSet<>();
                for (int i = 1; i <= IDS.size(); i++) {
                    String g = Match.gameForRound(seed, cycle * IDS.size() + i, IDS);
                    assertTrue(seen.add(g), "repeat within a cycle");
                    assertNotEquals(prev, g, "same game twice in a row");
                    prev = g;
                }
            }
        }
    }

    @Test
    void stateIsImmutable() {
        MatchState s = playRound(fresh(), 1, 2);
        assertThrows(UnsupportedOperationException.class, () -> s.history().clear());
    }
}
