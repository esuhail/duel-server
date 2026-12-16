package io.github.esuhail.duel.persistence;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Plain SQL through Spring's JdbcClient instead of JPA/Hibernate. Three tables
 * and a handful of queries don't need an ORM, and the important query (the
 * row-locking read in {@link #lockForUpdate}) is clearer as SQL than hidden
 * behind entity annotations.
 */
@Repository
public class PlayerRepository {
    public record Player(long id, String nickname, int rating, int games, int wins, OffsetDateTime createdAt) {}

    private final JdbcClient db;

    public PlayerRepository(JdbcClient db) {
        this.db = db;
    }

    public Player create(String nickname) {
        return db.sql("INSERT INTO players (nickname) VALUES (?) RETURNING *")
                .param(nickname)
                .query(Player.class)
                .single();
    }

    public Optional<Player> find(long id) {
        return db.sql("SELECT * FROM players WHERE id = ?").param(id).query(Player.class).optional();
    }

    public List<Player> leaderboard(int limit) {
        return db.sql("SELECT * FROM players WHERE games > 0 ORDER BY rating DESC, id LIMIT ?")
                .param(limit)
                .query(Player.class)
                .list();
    }

    /**
     * Read both players and lock their rows until the transaction ends, so two
     * matches finishing at once for the same player can't both read rating 1000
     * and overwrite each other (a lost update). Locking in id order means two
     * transactions always take the locks in the same order, which rules out a
     * deadlock between them.
     */
    public List<Player> lockForUpdate(long a, long b) {
        return db.sql("SELECT * FROM players WHERE id IN (?, ?) ORDER BY id FOR UPDATE")
                .params(a, b)
                .query(Player.class)
                .list();
    }

    public void recordResult(long id, int newRating, boolean won) {
        db.sql("UPDATE players SET rating = ?, games = games + 1, wins = wins + ? WHERE id = ?")
                .params(newRating, won ? 1 : 0, id)
                .update();
    }
}
