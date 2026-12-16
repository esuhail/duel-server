package io.github.esuhail.duel.persistence;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class MatchRepository {
    public record MatchRow(UUID id, long playerA, long playerB, long winner, int ratingChange, String endReason,
                           OffsetDateTime startedAt, OffsetDateTime endedAt) {}

    public record RoundRow(int n, int attempt, String gameId, long seed, int scoreA, int scoreB, Long winner) {}

    /** One line of a player's history, from that player's point of view. */
    public record RecentMatch(UUID id, long opponentId, String opponentNickname, boolean won, int ratingChange,
                              String endReason, OffsetDateTime endedAt) {}

    private final JdbcClient db;

    public MatchRepository(JdbcClient db) {
        this.db = db;
    }

    public void insert(MatchRow m, List<RoundRow> rounds) {
        db.sql("""
                INSERT INTO matches (id, player_a, player_b, winner, rating_change, end_reason, started_at, ended_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(m.id(), m.playerA(), m.playerB(), m.winner(), m.ratingChange(), m.endReason(),
                        m.startedAt(), m.endedAt())
                .update();
        for (RoundRow r : rounds) {
            db.sql("""
                    INSERT INTO rounds (match_id, n, attempt, game_id, seed, score_a, score_b, winner)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
                    .params(m.id(), r.n(), r.attempt(), r.gameId(), r.seed(), r.scoreA(), r.scoreB(), r.winner())
                    .update();
        }
    }

    public List<RecentMatch> recentFor(long playerId, int limit) {
        return db.sql("""
                SELECT m.id,
                       o.id AS opponent_id,
                       o.nickname AS opponent_nickname,
                       (m.winner = :p) AS won,
                       m.rating_change,
                       m.end_reason,
                       m.ended_at
                FROM matches m
                JOIN players o ON o.id = CASE WHEN m.player_a = :p THEN m.player_b ELSE m.player_a END
                WHERE m.player_a = :p OR m.player_b = :p
                ORDER BY m.ended_at DESC
                LIMIT :limit""")
                .param("p", playerId)
                .param("limit", limit)
                .query(RecentMatch.class)
                .list();
    }

    public List<RoundRow> rounds(UUID matchId) {
        return db.sql("SELECT n, attempt, game_id, seed, score_a, score_b, winner FROM rounds WHERE match_id = ? ORDER BY n, attempt")
                .param(matchId)
                .query(RoundRow.class)
                .list();
    }
}
