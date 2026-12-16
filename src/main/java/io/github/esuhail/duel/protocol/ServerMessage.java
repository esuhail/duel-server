package io.github.esuhail.duel.protocol;

import java.util.Map;

/**
 * Everything the server sends. Messages are written from the receiver's point
 * of view ("you" / "opponent") so the client never needs to know whether it is
 * slot A or B. The JSON {@code type} field is added by {@link MessageCodec}.
 */
public sealed interface ServerMessage {
    record Welcome(long playerId, String nickname, int rating) implements ServerMessage {}

    record Queued() implements ServerMessage {}

    record Unqueued() implements ServerMessage {}

    record Opponent(long id, String nickname, int rating) {}

    /** Also re-sent on reconnect, with the current score, so a refreshed page can rebuild its screen. */
    record MatchFound(String matchId, Opponent opponent, int rating, int bestOf, Map<String, Integer> wins)
            implements ServerMessage {}

    /** {@code startAt} and {@code serverNow} are server epoch millis, so the client can correct for clock skew. */
    record RoundStart(int round, int attempt, String gameId, long seed, long startAt, long serverNow, long durationMs)
            implements ServerMessage {}

    record AnswerAck(int round, int attempt, boolean accepted, String reason, Integer score) implements ServerMessage {}

    /** winner is "you", "opponent", or null for a tie (the round is replayed). */
    record RoundResult(int round, int attempt, String gameId, Map<String, Integer> scores, String winner,
                       Map<String, Integer> wins) implements ServerMessage {}

    record MatchOver(String winner, String reason, int ratingChange, int newRating) implements ServerMessage {}

    record OpponentDisconnected(long graceMs) implements ServerMessage {}

    record OpponentReconnected() implements ServerMessage {}

    record Error(String code, String message) implements ServerMessage {}

    record Pong(long t0, long serverNow) implements ServerMessage {}
}
