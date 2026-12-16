package io.github.esuhail.duel.referee;

import io.github.esuhail.duel.protocol.ServerMessage;

/** Where a match sends a player's messages. Implemented by the WebSocket connection; faked in tests. */
public interface PlayerChannel {
    /** Must not throw: a failed send is the transport's problem (it will close and report a disconnect). */
    void send(ServerMessage message);
}
