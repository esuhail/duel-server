package io.github.esuhail.duel.protocol;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Everything a client may send. A sealed interface means the WebSocket handler's
 * {@code switch} must cover every case, and the compiler says so if a new
 * message type is added and not handled.
 */
public sealed interface ClientMessage {
    record QueueJoin() implements ClientMessage {}

    record QueueLeave() implements ClientMessage {}

    /** "I've loaded the match screen, start the countdown." */
    record Ready() implements ClientMessage {}

    /**
     * One player action in the current round. {@code attempt} is beyond the
     * original spec but needed: a tied round is replayed with the same round
     * number, and without it a late answer from the old attempt would count
     * toward the new one.
     */
    record Answer(int round, int attempt, JsonNode payload) implements ClientMessage {}

    record Ping(long t0) implements ClientMessage {}

    /** Leave a match on purpose: forfeit now instead of after the reconnect grace period. */
    record Quit() implements ClientMessage {}
}
