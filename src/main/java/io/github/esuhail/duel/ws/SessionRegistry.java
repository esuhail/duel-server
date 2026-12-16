package io.github.esuhail.duel.ws;

import io.github.esuhail.duel.config.DuelProperties;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

/**
 * Which socket is each player's current one. One per player: a second tab or a
 * reconnect replaces the old socket, and the old socket's close event is then
 * ignored (see {@link #unregister}).
 *
 * Also the heartbeat: TCP can't always tell when the other side vanished (a
 * phone losing signal leaves a "half-open" connection that looks alive). Clients
 * ping every few seconds; a socket silent past the timeout is closed, which
 * triggers the normal disconnect/reconnect-grace path.
 */
@Component
public class SessionRegistry {
    private static final Logger log = LoggerFactory.getLogger(SessionRegistry.class);
    static final CloseStatus REPLACED = new CloseStatus(4000, "replaced by a newer connection");
    static final CloseStatus TIMED_OUT = new CloseStatus(4001, "heartbeat timeout");

    private final Map<Long, ClientConnection> byPlayer = new ConcurrentHashMap<>();
    private final Clock clock;
    private final DuelProperties props;

    public SessionRegistry(Clock clock, DuelProperties props) {
        this.clock = clock;
        this.props = props;
    }

    /** @return the connection this one replaced, if any (the caller closes it). */
    public Optional<ClientConnection> register(ClientConnection c) {
        return Optional.ofNullable(byPlayer.put(c.playerId(), c));
    }

    /** Removes {@code c} only if it is still the player's current connection. */
    public boolean unregister(ClientConnection c) {
        return byPlayer.remove(c.playerId(), c);
    }

    public Optional<ClientConnection> get(long playerId) {
        return Optional.ofNullable(byPlayer.get(playerId));
    }

    public int size() {
        return byPlayer.size();
    }

    @Scheduled(fixedDelay = 5_000)
    void closeSilentConnections() {
        long cutoff = clock.millis() - props.heartbeatTimeout().toMillis();
        for (ClientConnection c : byPlayer.values()) {
            if (c.lastSeenMillis() < cutoff) {
                log.info("closing silent connection for player {}", c.playerId());
                c.close(TIMED_OUT);
            }
        }
    }
}
