package io.github.esuhail.duel.matchmaking;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Elo-window matchmaking. A player first only meets opponents within ±100
 * rating; the window grows linearly to ±400 over 30 s. That trades match
 * quality for wait time: fair games when the queue is busy, a game at all when
 * it's quiet.
 *
 * A pair needs to fit inside BOTH players' windows, so a newcomer with a
 * narrow window isn't dragged into a lopsided match by someone who has waited
 * long. The longest-waiting player picks first, and takes the closest rating.
 *
 * Thread safety: every method is synchronized. Joins and leaves come from many
 * WebSocket threads, ticks from one scheduler thread; a single lock is simple,
 * correct, and nowhere near a bottleneck at this scale (a tick over 1,000
 * tickets is ~1M cheap comparisons, a few milliseconds).
 */
public class InMemoryMatchmaker implements Matchmaker {
    public static final int START_WINDOW = 100;
    public static final int MAX_WINDOW = 400;
    public static final Duration WIDEN_OVER = Duration.ofSeconds(30);

    private final Map<Long, Ticket> queue = new LinkedHashMap<>();

    /** Allowed rating gap after waiting {@code waited}. */
    public static int window(Duration waited) {
        double f = Math.min(1.0, Math.max(0, waited.toMillis()) / (double) WIDEN_OVER.toMillis());
        return (int) Math.round(START_WINDOW + (MAX_WINDOW - START_WINDOW) * f);
    }

    @Override
    public synchronized void join(Ticket t) {
        Ticket old = queue.get(t.playerId());
        queue.put(t.playerId(), old == null ? t : new Ticket(t.playerId(), t.rating(), old.joinedAt()));
    }

    @Override
    public synchronized boolean leave(long playerId) {
        return queue.remove(playerId) != null;
    }

    @Override
    public synchronized int size() {
        return queue.size();
    }

    @Override
    public synchronized List<Pair> tick(Instant now) {
        List<Ticket> waiting = new ArrayList<>(queue.values());
        waiting.sort(Comparator.comparing(Ticket::joinedAt));
        Set<Long> taken = new HashSet<>();
        List<Pair> pairs = new ArrayList<>();
        for (Ticket t : waiting) {
            if (taken.contains(t.playerId())) continue;
            int tWindow = window(Duration.between(t.joinedAt(), now));
            Ticket best = null;
            int bestGap = Integer.MAX_VALUE;
            for (Ticket o : waiting) {
                if (o == t || taken.contains(o.playerId())) continue;
                int gap = Math.abs(t.rating() - o.rating());
                int allowed = Math.min(tWindow, window(Duration.between(o.joinedAt(), now)));
                if (gap <= allowed && gap < bestGap) {
                    best = o;
                    bestGap = gap;
                }
            }
            if (best != null) {
                taken.add(t.playerId());
                taken.add(best.playerId());
                pairs.add(new Pair(t, best));
            }
        }
        taken.forEach(queue::remove);
        return pairs;
    }
}
