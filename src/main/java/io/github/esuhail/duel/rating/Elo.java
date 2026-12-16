package io.github.esuhail.duel.rating;

/**
 * Standard Elo. Each player has a rating; the expected score of A against B is
 * {@code 1 / (1 + 10^((Rb - Ra) / 400))}, so a 400-point gap means the stronger
 * player is expected to win 10 of 11. After a match, each rating moves by
 * {@code K * (actual - expected)}.
 *
 * K = 32 is the usual choice for new or casual players: ratings settle within a
 * few dozen games. The change is computed once and applied with opposite signs,
 * so rounding can't create or destroy rating points (it's zero-sum).
 */
public final class Elo {
    public static final int START = 1000;
    public static final int K = 32;

    private Elo() {}

    public static double expected(int rating, int opponentRating) {
        return 1.0 / (1.0 + Math.pow(10, (opponentRating - rating) / 400.0));
    }

    /** Points the winner gains and the loser loses (always >= 1, so every win counts). */
    public static int change(int winnerRating, int loserRating) {
        return Math.max(1, (int) Math.round(K * (1 - expected(winnerRating, loserRating))));
    }
}
