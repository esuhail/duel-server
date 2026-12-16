package io.github.esuhail.duel.ws;

import io.github.esuhail.duel.identity.TokenService.Identity;
import io.github.esuhail.duel.matchmaking.MatchmakingService;
import io.github.esuhail.duel.persistence.PlayerRepository;
import io.github.esuhail.duel.protocol.ClientMessage;
import io.github.esuhail.duel.protocol.MessageCodec;
import io.github.esuhail.duel.protocol.MessageCodec.BadMessage;
import io.github.esuhail.duel.protocol.ServerMessage;
import io.github.esuhail.duel.referee.MatchActor;
import io.github.esuhail.duel.referee.MatchRegistry;
import java.time.Clock;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * The WebSocket endpoint (/ws). It authenticates (in the handshake), validates,
 * and routes; it holds no game state itself.
 *
 * Plain WebSockets with our own JSON messages rather than STOMP: the protocol
 * is a handful of message types between a client and its own match, so STOMP's
 * topics, subscriptions and broker add machinery without solving a problem we
 * have, and a raw socket is easier for the browser client and load-test bots.
 *
 * A player can only ever reach their own match: the target match is looked up
 * from the authenticated player id, never from anything in the message.
 */
@Component
public class RankedSocketHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(RankedSocketHandler.class);
    static final String CONNECTION = "duel.connection";
    static final int MAX_BAD_MESSAGES = 20;
    static final CloseStatus TOO_MANY_BAD = new CloseStatus(4002, "too many invalid messages");

    private final MessageCodec codec;
    private final SessionRegistry sessions;
    private final MatchRegistry matches;
    private final MatchmakingService matchmaking;
    private final PlayerRepository players;
    private final Clock clock;
    /** Incoming message count, for the load test's throughput numbers. */
    private final AtomicLong received = new AtomicLong();

    public RankedSocketHandler(MessageCodec codec, SessionRegistry sessions, MatchRegistry matches,
                               MatchmakingService matchmaking, PlayerRepository players, Clock clock) {
        this.codec = codec;
        this.sessions = sessions;
        this.matches = matches;
        this.matchmaking = matchmaking;
        this.players = players;
        this.clock = clock;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        Identity id = (Identity) session.getAttributes().get(TokenHandshakeInterceptor.IDENTITY);
        var player = players.find(id.playerId());
        if (player.isEmpty()) { // token for a deleted player
            closeQuietly(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        ClientConnection c = new ClientConnection(session, id.playerId(), player.get().nickname(), codec, clock.millis());
        session.getAttributes().put(CONNECTION, c);
        sessions.register(c).ifPresent(old -> old.close(SessionRegistry.REPLACED));
        c.send(new ServerMessage.Welcome(c.playerId(), c.nickname(), player.get().rating()));
        matches.forPlayer(c.playerId()).ifPresent(m -> m.reconnected(c.playerId(), c));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage text) {
        received.incrementAndGet();
        ClientConnection c = (ClientConnection) session.getAttributes().get(CONNECTION);
        if (c == null) return;
        c.touch(clock.millis());
        ClientMessage msg;
        try {
            msg = codec.decode(text.getPayload());
        } catch (BadMessage e) {
            log.warn("bad message from player {}: {} ({})", c.playerId(), e.code(), e.getMessage());
            c.send(new ServerMessage.Error(e.code(), e.getMessage()));
            if (c.strike() > MAX_BAD_MESSAGES) c.close(TOO_MANY_BAD);
            return;
        }
        Optional<MatchActor> match = matches.forPlayer(c.playerId());
        switch (msg) {
            case ClientMessage.Ping p -> c.send(new ServerMessage.Pong(p.t0(), clock.millis()));
            case ClientMessage.QueueJoin q -> {
                if (match.isPresent()) c.send(new ServerMessage.Error("in_match", "Finish your current match first."));
                else matchmaking.join(c);
            }
            case ClientMessage.QueueLeave q -> {
                matchmaking.leave(c.playerId());
                c.send(new ServerMessage.Unqueued());
            }
            case ClientMessage.Ready r -> match.ifPresentOrElse(m -> m.ready(c.playerId()), () -> noMatch(c));
            case ClientMessage.Answer a -> match.ifPresentOrElse(m -> m.answer(c.playerId(), a), () -> noMatch(c));
            case ClientMessage.Quit q -> match.ifPresentOrElse(m -> m.quit(c.playerId()), () -> noMatch(c));
        }
    }

    private static void noMatch(ClientConnection c) {
        c.send(new ServerMessage.Error("no_match", "You are not in a match."));
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable error) {
        log.debug("transport error on {}: {}", session.getId(), error.getMessage());
        closeQuietly(session, CloseStatus.SERVER_ERROR);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        ClientConnection c = (ClientConnection) session.getAttributes().get(CONNECTION);
        if (c == null || !sessions.unregister(c)) return; // already replaced by a newer connection
        matchmaking.leave(c.playerId());
        matches.forPlayer(c.playerId()).ifPresent(m -> m.disconnected(c.playerId(), c));
    }

    public long messagesReceived() {
        return received.get();
    }

    private static void closeQuietly(WebSocketSession s, CloseStatus status) {
        try {
            s.close(status);
        } catch (Exception ignored) {
            // already closed
        }
    }
}
