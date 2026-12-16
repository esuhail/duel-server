package io.github.esuhail.duel.rating;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.esuhail.duel.TestcontainersConfig;
import io.github.esuhail.duel.persistence.MatchRepository;
import io.github.esuhail.duel.persistence.MatchRepository.RoundRow;
import io.github.esuhail.duel.persistence.PlayerRepository;
import io.github.esuhail.duel.persistence.PlayerRepository.Player;
import io.github.esuhail.duel.rating.MatchResultService.FinishedMatch;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfig.class)
class MatchResultServiceTest {
    @Autowired MatchResultService service;
    @Autowired PlayerRepository players;
    @Autowired MatchRepository matches;

    static FinishedMatch match(Player a, Player b, Player winner) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        return new FinishedMatch(UUID.randomUUID(), a.id(), b.id(), winner.id(), "wins", now.minusMinutes(3), now,
                List.of(new RoundRow(1, 0, "math", 99L, 12, 9, winner.id()),
                        new RoundRow(2, 0, "reaction", 7L, 240, 240, null),
                        new RoundRow(2, 1, "reaction", 8L, 230, 260, winner.id())));
    }

    @Test
    void savesMatchRoundsAndRatingsTogether() {
        Player a = players.create("alice"), b = players.create("bob");
        FinishedMatch m = match(a, b, a);
        MatchResultService.RatingChange rc = service.record(m);

        assertEquals(16, rc.change());
        Player a2 = players.find(a.id()).orElseThrow(), b2 = players.find(b.id()).orElseThrow();
        assertEquals(1016, a2.rating());
        assertEquals(984, b2.rating());
        assertEquals(1, a2.wins());
        assertEquals(1, b2.games());
        assertEquals(0, b2.wins());
        assertEquals(3, matches.rounds(m.id()).size());
        var recent = matches.recentFor(b.id(), 10);
        assertEquals(1, recent.size());
        assertEquals("alice", recent.get(0).opponentNickname());
        assertTrue(!recent.get(0).won());
    }

    @Test
    void failedInsertRollsBackRatings() {
        Player a = players.create("carol"), b = players.create("dave");
        FinishedMatch m = match(a, b, a);
        service.record(m);
        try {
            service.record(m); // same match id: primary key violation after the rating updates
        } catch (RuntimeException expected) {
            // ignore
        }
        assertEquals(1016, players.find(a.id()).orElseThrow().rating(), "second, failed record left no trace");
        assertEquals(1, players.find(a.id()).orElseThrow().games());
    }

    @Test
    void concurrentMatchesForSamePlayerDontLoseUpdates() throws Exception {
        Player hub = players.create("hub");
        List<Player> others = new ArrayList<>();
        for (int i = 0; i < 20; i++) others.add(players.create("opp" + i));
        try (ExecutorService pool = Executors.newFixedThreadPool(5)) {
            List<Future<?>> done = new ArrayList<>();
            for (Player o : others) done.add(pool.submit(() -> service.record(match(hub, o, hub))));
            for (Future<?> f : done) f.get();
        }
        Player h = players.find(hub.id()).orElseThrow();
        assertEquals(20, h.games(), "every match counted: row locks prevent lost updates");
        assertEquals(20, h.wins());
        int lost = others.stream().mapToInt(o -> 1000 - players.find(o.id()).orElseThrow().rating()).sum();
        assertEquals(h.rating() - 1000, lost, "rating is zero-sum");
    }
}
