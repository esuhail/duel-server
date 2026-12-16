package io.github.esuhail.duel.match;

import io.github.esuhail.duel.game.Rng;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Java port of the frontend's match reducer (src/core/match.ts), for ranked play.
 *
 * Same design as the TS original: a pure function {@code (state, event) -> state}
 * with no I/O, clocks or randomness inside. Time arrives as {@code startAt},
 * randomness as seeds. That keeps the rules testable without sockets or threads,
 * and it is what makes the concurrency story simple: the per-match actor
 * (added with the WebSocket layer) owns one {@link MatchState} and feeds it events
 * one at a time, so this code never needs a lock.
 *
 * Differences from the TS version, all because a server referee pairs strangers:
 * players are slots A and B instead of host/guest; there is no lobby join,
 * best-of config, or rematch (matchmaking creates a fresh match instead).
 */
public final class Match {
    private Match() {}

    public enum Slot {
        A, B;
        public Slot other() { return this == A ? B : A; }
    }

    public enum Better { HIGHER, LOWER }

    public enum Phase { WAITING, COUNTDOWN, PLAYING, ROUND_RESULT, MATCH_OVER }

    public enum EndReason { WINS, FORFEIT }

    public record GameRule(String id, Better better) {}

    /** The round in progress. Scores are null until that player's result is in. */
    public record CurrentRound(int round, int attempt, String gameId, long seed, long startAt, Integer scoreA, Integer scoreB) {
        Integer score(Slot s) { return s == Slot.A ? scoreA : scoreB; }

        CurrentRound withScore(Slot s, int v) {
            return s == Slot.A
                    ? new CurrentRound(round, attempt, gameId, seed, startAt, v, scoreB)
                    : new CurrentRound(round, attempt, gameId, seed, startAt, scoreA, v);
        }
    }

    /** {@code winner == null} means a tie: the round is replayed with a new seed. */
    public record RoundResult(int round, int attempt, String gameId, int scoreA, int scoreB, Slot winner) {}

    public record MatchState(
            Phase phase,
            int bestOf,
            long matchSeed,
            List<GameRule> games,
            int winsA,
            int winsB,
            boolean connectedA,
            boolean connectedB,
            CurrentRound current,
            List<RoundResult> history,
            Slot winner,
            EndReason endReason) {

        public MatchState {
            games = List.copyOf(games);
            history = List.copyOf(history);
        }

        public int wins(Slot s) { return s == Slot.A ? winsA : winsB; }

        public boolean connected(Slot s) { return s == Slot.A ? connectedA : connectedB; }

        Builder toBuilder() { return new Builder(this); }
    }

    public sealed interface MatchEvent permits RoundStart, Go, Score, MatchOverEvent, Forfeit, Connection {}

    public record RoundStart(int round, int attempt, String gameId, long seed, long startAt) implements MatchEvent {}

    public record Go() implements MatchEvent {}

    public record Score(Slot player, int round, int attempt, int value) implements MatchEvent {}

    public record MatchOverEvent() implements MatchEvent {}

    public record Forfeit(Slot player) implements MatchEvent {}

    public record Connection(Slot player, boolean connected) implements MatchEvent {}

    public static int winsNeeded(int bestOf) { return bestOf / 2 + 1; }

    public static MatchState create(int bestOf, long matchSeed, List<GameRule> games) {
        if (bestOf != 3 && bestOf != 5) throw new IllegalArgumentException("bestOf must be 3 or 5");
        if (games.isEmpty()) throw new IllegalArgumentException("need at least one game");
        return new MatchState(Phase.WAITING, bestOf, matchSeed, games, 0, 0, true, true, null, List.of(), null, null);
    }

    /**
     * Which game is played in round {@code round} (1-based)? Shuffled once per cycle so
     * no game repeats until all have been played, and a cycle never starts with the
     * game that ended the previous one. Must match TS exactly (see test vectors).
     */
    public static String gameForRound(long matchSeed, int round, List<String> gameIds) {
        int n = gameIds.size();
        int idx = round - 1;
        return cycleOrder(matchSeed, idx / n, gameIds).get(idx % n);
    }

    private static List<String> cycleOrder(long matchSeed, int k, List<String> gameIds) {
        int n = gameIds.size();
        List<String> order = new ArrayList<>(new Rng(Rng.deriveSeed(matchSeed, "order", k)).shuffle(gameIds));
        if (k > 0 && n > 1) {
            String prevLast = cycleOrder(matchSeed, k - 1, gameIds).get(n - 1);
            if (order.get(0).equals(prevLast)) {
                order.set(0, order.get(1));
                order.set(1, prevLast);
            }
        }
        return order;
    }

    /** Each (round, attempt) gets its own puzzle seed, so a tie replays a new puzzle. */
    public static long seedForRound(long matchSeed, int round, int attempt) {
        return Rng.deriveSeed(matchSeed, "round", round, attempt);
    }

    /** The next roundStart the referee should issue, or null if the match can't advance now. */
    public static RoundStart nextRoundStart(MatchState s, long startAt) {
        if (!s.connectedA() || !s.connectedB()) return null;
        List<String> ids = s.games().stream().map(GameRule::id).toList();
        int round, attempt;
        String gameId;
        if (s.phase() == Phase.WAITING) {
            round = 1;
            attempt = 0;
            gameId = gameForRound(s.matchSeed(), 1, ids);
        } else if (s.phase() == Phase.ROUND_RESULT && s.winner() == null) {
            RoundResult last = s.history().get(s.history().size() - 1);
            boolean tie = last.winner() == null;
            round = tie ? last.round() : last.round() + 1;
            attempt = tie ? last.attempt() + 1 : 0;
            gameId = tie ? last.gameId() : gameForRound(s.matchSeed(), round, ids);
        } else if ((s.phase() == Phase.COUNTDOWN || s.phase() == Phase.PLAYING) && s.current() != null) {
            // Replay the interrupted round with a fresh puzzle (used after a reconnect).
            round = s.current().round();
            attempt = s.current().attempt() + 1;
            gameId = s.current().gameId();
        } else {
            return null;
        }
        return new RoundStart(round, attempt, gameId, seedForRound(s.matchSeed(), round, attempt), startAt);
    }

    public static Slot compareScores(Better better, int a, int b) {
        if (a == b) return null;
        boolean aBetter = better == Better.HIGHER ? a > b : a < b;
        return aBetter ? Slot.A : Slot.B;
    }

    /**
     * Apply one event. Invalid or stale events return the same state instead of
     * throwing: over a network, late and duplicate messages are normal, not bugs.
     * Callers detect rejection with {@code next == state}.
     */
    public static MatchState reduce(MatchState s, MatchEvent event) {
        Objects.requireNonNull(event);
        return switch (event) {
            case Connection c -> s.connected(c.player()) == c.connected()
                    ? s
                    : s.toBuilder().connected(c.player(), c.connected()).build();

            case RoundStart rs -> {
                boolean ok = s.phase() == Phase.WAITING
                        || (s.phase() == Phase.ROUND_RESULT && s.winner() == null)
                        || s.phase() == Phase.COUNTDOWN
                        || s.phase() == Phase.PLAYING;
                if (!ok || s.games().stream().noneMatch(g -> g.id().equals(rs.gameId()))) yield s;
                yield s.toBuilder()
                        .phase(Phase.COUNTDOWN)
                        .current(new CurrentRound(rs.round(), rs.attempt(), rs.gameId(), rs.seed(), rs.startAt(), null, null))
                        .build();
            }

            case Go g -> s.phase() == Phase.COUNTDOWN ? s.toBuilder().phase(Phase.PLAYING).build() : s;

            case Score sc -> applyScore(s, sc);

            case MatchOverEvent m -> s.phase() == Phase.ROUND_RESULT && s.winner() != null
                    ? s.toBuilder().phase(Phase.MATCH_OVER).build()
                    : s;

            case Forfeit f -> s.phase() == Phase.MATCH_OVER
                    ? s
                    : s.toBuilder().phase(Phase.MATCH_OVER).winner(f.player().other()).endReason(EndReason.FORFEIT).build();
        };
    }

    private static MatchState applyScore(MatchState s, Score e) {
        CurrentRound cur = s.current();
        if (s.phase() != Phase.COUNTDOWN && s.phase() != Phase.PLAYING) return s;
        if (cur == null || cur.round() != e.round() || cur.attempt() != e.attempt()) return s;
        if (cur.score(e.player()) != null) return s;

        CurrentRound next = cur.withScore(e.player(), e.value());
        if (next.scoreA() == null || next.scoreB() == null) return s.toBuilder().current(next).build();

        Better better = s.games().stream().filter(g -> g.id().equals(cur.gameId())).findFirst().orElseThrow().better();
        Slot roundWinner = compareScores(better, next.scoreA(), next.scoreB());
        List<RoundResult> history = new ArrayList<>(s.history());
        history.add(new RoundResult(cur.round(), cur.attempt(), cur.gameId(), next.scoreA(), next.scoreB(), roundWinner));

        Builder b = s.toBuilder().phase(Phase.ROUND_RESULT).current(next).history(history);
        if (roundWinner != null) {
            int wins = s.wins(roundWinner) + 1;
            b.wins(roundWinner, wins);
            if (wins >= winsNeeded(s.bestOf())) b.winner(roundWinner).endReason(EndReason.WINS);
        }
        return b.build();
    }

    /** Small mutable helper so "copy with one field changed" stays readable on a 12-field record. */
    static final class Builder {
        private Phase phase;
        private final int bestOf;
        private final long matchSeed;
        private final List<GameRule> games;
        private int winsA, winsB;
        private boolean connectedA, connectedB;
        private CurrentRound current;
        private List<RoundResult> history;
        private Slot winner;
        private EndReason endReason;

        Builder(MatchState s) {
            phase = s.phase();
            bestOf = s.bestOf();
            matchSeed = s.matchSeed();
            games = s.games();
            winsA = s.winsA();
            winsB = s.winsB();
            connectedA = s.connectedA();
            connectedB = s.connectedB();
            current = s.current();
            history = s.history();
            winner = s.winner();
            endReason = s.endReason();
        }

        Builder phase(Phase p) { phase = p; return this; }
        Builder current(CurrentRound c) { current = c; return this; }
        Builder history(List<RoundResult> h) { history = h; return this; }
        Builder winner(Slot w) { winner = w; return this; }
        Builder endReason(EndReason r) { endReason = r; return this; }

        Builder wins(Slot s, int n) {
            if (s == Slot.A) winsA = n; else winsB = n;
            return this;
        }

        Builder connected(Slot s, boolean c) {
            if (s == Slot.A) connectedA = c; else connectedB = c;
            return this;
        }

        MatchState build() {
            return new MatchState(phase, bestOf, matchSeed, games, winsA, winsB, connectedA, connectedB, current, history, winner, endReason);
        }
    }
}
