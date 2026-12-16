package io.github.esuhail.duel.referee;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs tasks one at a time, in the order submitted, on a shared backing
 * executor. This is the "mailbox" that makes a match an actor.
 *
 * Why not one thread per match? Most of a match is waiting (countdowns, 30-60 s
 * rounds), so a dedicated platform thread per match would be ~1 MB of stack
 * doing nothing. Instead a match only holds a thread while it has messages to
 * process, then gives it back. The backing executor uses Java 21 virtual
 * threads, so the occasional blocking call (saving a finished match to
 * Postgres) doesn't tie up a scarce OS thread either.
 *
 * Correctness: at most one drain loop runs per SerialExecutor ({@code running}
 * flag), and every hand-off goes through {@code synchronized}, which also makes
 * each task's writes visible to the next task even if it runs on another thread.
 */
public final class SerialExecutor implements Executor {
    private static final Logger log = LoggerFactory.getLogger(SerialExecutor.class);

    private final Executor backing;
    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private boolean running;

    public SerialExecutor(Executor backing) {
        this.backing = backing;
    }

    @Override
    public void execute(Runnable task) {
        synchronized (this) {
            tasks.add(task);
            if (running) return;
            running = true;
        }
        backing.execute(this::drain);
    }

    private void drain() {
        while (true) {
            Runnable next;
            synchronized (this) {
                next = tasks.poll();
                if (next == null) {
                    running = false;
                    return;
                }
            }
            try {
                next.run();
            } catch (RuntimeException e) {
                // One bad event must not stop the match from processing the rest.
                log.error("match task failed", e);
            }
        }
    }
}
