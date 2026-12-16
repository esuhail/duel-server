package io.github.esuhail.duel.matchmaking;

import io.github.esuhail.duel.matchmaking.Matchmaker.Pair;
import io.github.esuhail.duel.matchmaking.Matchmaker.Ticket;
import io.github.esuhail.duel.persistence.PlayerRepository;
import io.github.esuhail.duel.protocol.ServerMessage;
import io.github.esuhail.duel.referee.MatchActor.PlayerInfo;
import io.github.esuhail.duel.referee.MatchRegistry;
import io.github.esuhail.duel.ws.ClientConnection;
import io.github.esuhail.duel.ws.SessionRegistry;
import java.time.Clock;
import java.util.Optional;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Glue between sockets and the {@link Matchmaker}: queue on request, start matches on each tick. */
@Service
public class MatchmakingService {
    private final Matchmaker matchmaker = new InMemoryMatchmaker();
    private final PlayerRepository players;
    private final SessionRegistry sessions;
    private final MatchRegistry matches;
    private final Clock clock;

    public MatchmakingService(PlayerRepository players, SessionRegistry sessions, MatchRegistry matches, Clock clock) {
        this.players = players;
        this.sessions = sessions;
        this.matches = matches;
        this.clock = clock;
    }

    /** Queues the player at their current rating (read fresh, it may have changed since they connected). */
    public void join(ClientConnection c) {
        int rating = players.find(c.playerId()).map(PlayerRepository.Player::rating).orElseThrow();
        matchmaker.join(new Ticket(c.playerId(), rating, clock.instant()));
        c.send(new ServerMessage.Queued());
    }

    public void leave(long playerId) {
        matchmaker.leave(playerId);
    }

    public int queued() {
        return matchmaker.size();
    }

    @Scheduled(fixedDelayString = "${duel.matchmaking-tick-ms:250}")
    public void tick() {
        for (Pair p : matchmaker.tick(clock.instant())) {
            Optional<ClientConnection> a = sessions.get(p.a().playerId());
            Optional<ClientConnection> b = sessions.get(p.b().playerId());
            // Someone may have disconnected or started another match since queueing: requeue whoever is still waiting.
            boolean aOk = a.isPresent() && matches.forPlayer(p.a().playerId()).isEmpty();
            boolean bOk = b.isPresent() && matches.forPlayer(p.b().playerId()).isEmpty();
            if (aOk && bOk) {
                matches.start(info(a.get(), p.a()), a.get(), info(b.get(), p.b()), b.get());
            } else {
                if (aOk) matchmaker.join(p.a());
                if (bOk) matchmaker.join(p.b());
            }
        }
    }

    private static PlayerInfo info(ClientConnection c, Ticket t) {
        return new PlayerInfo(t.playerId(), c.nickname(), t.rating());
    }
}
