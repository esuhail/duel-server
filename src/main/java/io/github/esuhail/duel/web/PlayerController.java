package io.github.esuhail.duel.web;

import io.github.esuhail.duel.persistence.MatchRepository;
import io.github.esuhail.duel.persistence.MatchRepository.RecentMatch;
import io.github.esuhail.duel.persistence.PlayerRepository;
import io.github.esuhail.duel.persistence.PlayerRepository.Player;
import java.util.List;
import java.util.stream.IntStream;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public, read-only views: the leaderboard and player profiles. */
@RestController
public class PlayerController {
    public static final int MAX_LIMIT = 100;

    public record LeaderboardEntry(int rank, long id, String nickname, int rating, int games, int wins) {}

    public record Profile(long id, String nickname, int rating, int games, int wins, int losses, List<RecentMatch> recent) {}

    private final PlayerRepository players;
    private final MatchRepository matches;

    public PlayerController(PlayerRepository players, MatchRepository matches) {
        this.players = players;
        this.matches = matches;
    }

    @GetMapping("/leaderboard")
    public List<LeaderboardEntry> leaderboard(@RequestParam(defaultValue = "50") int limit) {
        // Clamp instead of erroring: ?limit=100000 shouldn't be a way to make us read the whole table.
        int n = Math.max(1, Math.min(MAX_LIMIT, limit));
        List<Player> top = players.leaderboard(n);
        return IntStream.range(0, top.size())
                .mapToObj(i -> {
                    Player p = top.get(i);
                    return new LeaderboardEntry(i + 1, p.id(), p.nickname(), p.rating(), p.games(), p.wins());
                })
                .toList();
    }

    @GetMapping("/players/{id}")
    public ResponseEntity<Profile> player(@PathVariable long id) {
        return players.find(id)
                .map(p -> new Profile(p.id(), p.nickname(), p.rating(), p.games(), p.wins(), p.games() - p.wins(),
                        matches.recentFor(id, 10)))
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
