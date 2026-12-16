package io.github.esuhail.duel.referee;

import io.github.esuhail.duel.config.DuelProperties;
import io.github.esuhail.duel.rating.MatchResultService;
import io.github.esuhail.duel.rating.MatchResultService.FinishedMatch;
import io.github.esuhail.duel.rating.MatchResultService.RatingChange;
import io.github.esuhail.duel.referee.MatchActor.PlayerInfo;
import jakarta.annotation.PreDestroy;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import org.springframework.stereotype.Component;

/**
 * Live matches, indexed by player. The only shared structure between matches is
 * this concurrent map, used for lookup; each match's state lives inside its
 * own actor.
 */
@Component
public class MatchRegistry {
    private final Map<Long, MatchActor> byPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, MatchActor> byId = new ConcurrentHashMap<>();
    private final MatchResultService results;
    private final DuelProperties props;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1);
    private final Timers timers;

    public MatchRegistry(MatchResultService results, DuelProperties props, Clock clock) {
        this.results = results;
        this.props = props;
        this.clock = clock;
        scheduler.setRemoveOnCancelPolicy(true); // cancelled round timers don't pile up in the queue
        this.timers = Timers.of(scheduler);
    }

    public MatchActor start(PlayerInfo a, PlayerChannel channelA, PlayerInfo b, PlayerChannel channelB) {
        // The server picks the seed with a CSPRNG, so neither player can choose or predict puzzles.
        long seed = Integer.toUnsignedLong(random.nextInt());
        var settings = new MatchActor.Settings(props.bestOf(), props.games(), props.countdown(), props.betweenRounds(),
                props.readyTimeout(), props.reconnectGrace());
        MatchActor actor = new MatchActor(UUID.randomUUID(), a, b, channelA, channelB, seed, settings, clock, executor, timers,
                new MatchActor.Hooks() {
                    @Override
                    public RatingChange record(FinishedMatch m) {
                        return results.record(m);
                    }

                    @Override
                    public void closed(MatchActor x) {
                        remove(x);
                    }
                });
        byId.put(actor.id(), actor);
        byPlayer.put(a.id(), actor);
        byPlayer.put(b.id(), actor);
        actor.start();
        return actor;
    }

    public Optional<MatchActor> forPlayer(long playerId) {
        return Optional.ofNullable(byPlayer.get(playerId));
    }

    public int activeMatches() {
        return byId.size();
    }

    private void remove(MatchActor actor) {
        byId.remove(actor.id());
        for (long p : actor.playerIds()) byPlayer.remove(p, actor);
    }

    @PreDestroy
    void shutdown() {
        scheduler.shutdownNow();
        executor.shutdown();
    }
}
