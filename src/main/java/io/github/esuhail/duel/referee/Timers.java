package io.github.esuhail.duel.referee;

import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Delayed tasks, behind an interface so match tests can step time manually
 * instead of sleeping through 30-second rounds.
 */
public interface Timers {
    interface Handle {
        void cancel();
    }

    Handle schedule(Duration delay, Runnable task);

    /** Production: one shared scheduler thread for every match's timers. Tasks just post to a mailbox, so one thread is plenty. */
    static Timers of(ScheduledExecutorService scheduler) {
        return (delay, task) -> {
            ScheduledFuture<?> f = scheduler.schedule(task, Math.max(0, delay.toMillis()), TimeUnit.MILLISECONDS);
            return () -> f.cancel(false);
        };
    }
}
