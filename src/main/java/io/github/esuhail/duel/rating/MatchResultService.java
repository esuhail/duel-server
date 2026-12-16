package io.github.esuhail.duel.rating;

import io.github.esuhail.duel.persistence.MatchRepository;
import io.github.esuhail.duel.persistence.MatchRepository.MatchRow;
import io.github.esuhail.duel.persistence.MatchRepository.RoundRow;
import io.github.esuhail.duel.persistence.PlayerRepository;
import io.github.esuhail.duel.persistence.PlayerRepository.Player;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Saves a finished match and applies the Elo change, all in one transaction:
 * either the match row, its rounds, and both rating updates are written, or
 * none are. A crash halfway can't leave a match recorded without its rating
 * change, or a rating changed with no match to explain it.
 */
@Service
public class MatchResultService {
    public record FinishedMatch(UUID id, long playerA, long playerB, long winner, String endReason,
                                OffsetDateTime startedAt, OffsetDateTime endedAt, List<RoundRow> rounds) {}

    /** Ratings after the match; {@code change} is what the winner gained and the loser lost. */
    public record RatingChange(int change, int winnerRating, int loserRating) {}

    private final PlayerRepository players;
    private final MatchRepository matches;

    public MatchResultService(PlayerRepository players, MatchRepository matches) {
        this.players = players;
        this.matches = matches;
    }

    @Transactional
    public RatingChange record(FinishedMatch m) {
        long loserId = m.winner() == m.playerA() ? m.playerB() : m.playerA();
        // Lock and read the CURRENT ratings inside the transaction, not ratings
        // cached when the match started: the player may have finished another
        // match since (e.g. after a reconnect race).
        List<Player> locked = players.lockForUpdate(m.playerA(), m.playerB());
        if (locked.size() != 2) throw new IllegalStateException("players missing for match " + m.id());
        Player winner = locked.stream().filter(p -> p.id() == m.winner()).findFirst().orElseThrow();
        Player loser = locked.stream().filter(p -> p.id() == loserId).findFirst().orElseThrow();

        int change = Elo.change(winner.rating(), loser.rating());
        int winnerRating = winner.rating() + change;
        int loserRating = loser.rating() - change;
        players.recordResult(winner.id(), winnerRating, true);
        players.recordResult(loser.id(), loserRating, false);
        matches.insert(new MatchRow(m.id(), m.playerA(), m.playerB(), m.winner(), change, m.endReason(),
                m.startedAt(), m.endedAt()), m.rounds());
        return new RatingChange(change, winnerRating, loserRating);
    }
}
