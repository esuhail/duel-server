package io.github.esuhail.duel.matchmaking;

import java.time.Instant;
import java.util.List;

/**
 * The matchmaking queue, behind an interface so the in-memory version could be
 * swapped for a shared store (e.g. a Redis sorted set keyed by rating) if the
 * server ever ran as more than one instance. Callers only see join/leave/tick.
 */
public interface Matchmaker {
    record Ticket(long playerId, int rating, Instant joinedAt) {}

    record Pair(Ticket a, Ticket b) {}

    /** Add or refresh a player's ticket. Re-joining keeps the original wait time. */
    void join(Ticket ticket);

    /** @return true if the player was queued. */
    boolean leave(long playerId);

    /** Pair up whoever can be paired right now and remove them from the queue. */
    List<Pair> tick(Instant now);

    int size();
}
