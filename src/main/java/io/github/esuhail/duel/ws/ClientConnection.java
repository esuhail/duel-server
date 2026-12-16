package io.github.esuhail.duel.ws;

import io.github.esuhail.duel.protocol.MessageCodec;
import io.github.esuhail.duel.protocol.ServerMessage;
import io.github.esuhail.duel.referee.PlayerChannel;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

/**
 * One player's socket.
 *
 * A raw WebSocketSession is not safe to send on from two threads at once, and
 * here several threads do send: the match actor, the matchmaker, and the
 * handler replying to pings. ConcurrentWebSocketSessionDecorator serializes
 * sends and buffers them; if a client stops reading (slow or dead network) and
 * the buffer or send time limit is exceeded, it closes the session instead of
 * letting one bad connection back up a match thread.
 */
public final class ClientConnection implements PlayerChannel {
    private static final Logger log = LoggerFactory.getLogger(ClientConnection.class);
    static final int SEND_TIME_LIMIT_MS = 5_000;
    static final int BUFFER_LIMIT_BYTES = 64 * 1024;

    private final WebSocketSession session;
    private final long playerId;
    private final String nickname;
    private final MessageCodec codec;
    private final AtomicInteger badMessages = new AtomicInteger();
    private volatile long lastSeenMillis;

    public ClientConnection(WebSocketSession raw, long playerId, String nickname, MessageCodec codec, long nowMillis) {
        this.session = new ConcurrentWebSocketSessionDecorator(raw, SEND_TIME_LIMIT_MS, BUFFER_LIMIT_BYTES);
        this.playerId = playerId;
        this.nickname = nickname;
        this.codec = codec;
        this.lastSeenMillis = nowMillis;
    }

    public long playerId() { return playerId; }

    public String nickname() { return nickname; }

    public String sessionId() { return session.getId(); }

    @Override
    public void send(ServerMessage message) {
        if (!session.isOpen()) return;
        try {
            session.sendMessage(new TextMessage(codec.encode(message)));
        } catch (IOException | RuntimeException e) {
            // Includes SessionLimitExceededException (client not reading fast enough).
            // Never let one player's dead socket throw into the match actor.
            log.debug("send to player {} failed: {}", playerId, e.getMessage());
            close(CloseStatus.SESSION_NOT_RELIABLE);
        }
    }

    public void touch(long nowMillis) { lastSeenMillis = nowMillis; }

    public long lastSeenMillis() { return lastSeenMillis; }

    /** Counts malformed messages; returns the new total. */
    public int strike() { return badMessages.incrementAndGet(); }

    public void close(CloseStatus status) {
        try {
            session.close(status);
        } catch (IOException e) {
            log.debug("close failed for player {}", playerId, e);
        }
    }
}
