package io.github.esuhail.duel.referee;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.esuhail.duel.protocol.ClientMessage;
import io.github.esuhail.duel.protocol.ServerMessage;
import io.github.esuhail.duel.rating.MatchResultService.FinishedMatch;
import io.github.esuhail.duel.rating.MatchResultService.RatingChange;
import io.github.esuhail.duel.referee.MatchActor.PlayerInfo;
import io.github.esuhail.duel.referee.MatchActor.Settings;
import io.github.esuhail.duel.referee.judge.ReactionJudge;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Drives a match deterministically: a manual clock, manual timers, and a
 * same-thread executor, so a 30-second reconnect window takes microseconds and
 * every test is repeatable.
 */
class MatchActorTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static final PlayerInfo ALICE = new PlayerInfo(1, "alice", 1000);
    static final PlayerInfo BOB = new PlayerInfo(2, "bob", 1000);

    /** Clock + timers that only move when told to. */
    static final class ManualTime extends Clock implements Timers {
        record Task(long due, long seq, Runnable run, boolean[] cancelled) {}

        long now = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();
        long seq;
        final List<Task> tasks = new ArrayList<>();

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }

        @Override
        public Handle schedule(Duration delay, Runnable task) {
            boolean[] cancelled = {false};
            tasks.add(new Task(now + delay.toMillis(), seq++, task, cancelled));
            return () -> cancelled[0] = true;
        }

        void advance(Duration d) {
            long target = now + d.toMillis();
            while (true) {
                Task next = tasks.stream().filter(t -> t.due <= target)
                        .min(Comparator.comparingLong(Task::due).thenComparingLong(Task::seq)).orElse(null);
                if (next == null) break;
                tasks.remove(next);
                now = Math.max(now, next.due);
                if (!next.cancelled[0]) next.run.run();
            }
            now = target;
        }
    }

    static final class Inbox implements PlayerChannel {
        final List<ServerMessage> got = new ArrayList<>();

        @Override public void send(ServerMessage m) { got.add(m); }

        <T extends ServerMessage> List<T> all(Class<T> type) {
            return got.stream().filter(type::isInstance).map(type::cast).toList();
        }

        <T extends ServerMessage> T last(Class<T> type) {
            List<T> l = all(type);
            return l.isEmpty() ? null : l.get(l.size() - 1);
        }
    }

    ManualTime time;
    Inbox a, b;
    List<FinishedMatch> saved;
    boolean closed;
    MatchActor actor;

    static final Settings SETTINGS = new Settings(3, List.of("reaction"), Duration.ofSeconds(3), Duration.ofSeconds(4),
            Duration.ofSeconds(20), Duration.ofSeconds(30));

    @BeforeEach
    void setUp() {
        time = new ManualTime();
        a = new Inbox();
        b = new Inbox();
        saved = new ArrayList<>();
        closed = false;
        actor = new MatchActor(UUID.randomUUID(), ALICE, BOB, a, b, 777, SETTINGS, time, Runnable::run, time,
                new MatchActor.Hooks() {
                    public RatingChange record(FinishedMatch m) {
                        saved.add(m);
                        return new RatingChange(16, 1016, 984);
                    }

                    public void closed(MatchActor x) { closed = true; }
                });
        actor.start();
    }

    void bothReady() {
        actor.ready(1);
        actor.ready(2);
    }

    void react(long playerId, ServerMessage.RoundStart rs, int ms) {
        actor.answer(playerId, new ClientMessage.Answer(rs.round(), rs.attempt(),
                JSON.createObjectNode().set("timesMs", JSON.valueToTree(List.of(ms, ms, ms)))));
    }

    /** Advance past the countdown and all three flashes, then both players answer. */
    void playReactionRound(int aliceMs, int bobMs) {
        ServerMessage.RoundStart rs = a.last(ServerMessage.RoundStart.class);
        time.advance(Duration.ofSeconds(3 + 15));
        react(1, rs, aliceMs);
        react(2, rs, bobMs);
    }

    @Test
    void bothPlayersGetMatchFoundThenRoundStartsWhenBothReady() {
        assertEquals("bob", a.last(ServerMessage.MatchFound.class).opponent().nickname());
        assertEquals("alice", b.last(ServerMessage.MatchFound.class).opponent().nickname());
        actor.ready(1);
        assertTrue(a.all(ServerMessage.RoundStart.class).isEmpty());
        actor.ready(2);
        ServerMessage.RoundStart rs = a.last(ServerMessage.RoundStart.class);
        assertEquals("reaction", rs.gameId());
        assertEquals(rs, b.last(ServerMessage.RoundStart.class), "both get the same seed and start time");
        assertEquals(time.millis() + 3000, rs.startAt());
    }

    @Test
    void fullMatchIsWonAndSavedOnce() {
        bothReady();
        playReactionRound(200, 300);
        assertEquals("you", a.last(ServerMessage.RoundResult.class).winner());
        time.advance(Duration.ofSeconds(4));
        playReactionRound(210, 290);

        ServerMessage.MatchOver over = a.last(ServerMessage.MatchOver.class);
        assertEquals("you", over.winner());
        assertEquals(16, over.ratingChange());
        assertEquals(-16, b.last(ServerMessage.MatchOver.class).ratingChange());
        assertEquals(1, saved.size());
        assertEquals(ALICE.id(), saved.get(0).winner());
        assertEquals(2, saved.get(0).rounds().size());
        assertNotNull(saved.get(0).rounds().get(0).seed());
        assertTrue(closed);
    }

    @Test
    void tieReplaysTheRound() {
        bothReady();
        playReactionRound(250, 250);
        assertEquals(null, a.last(ServerMessage.RoundResult.class).winner());
        time.advance(Duration.ofSeconds(4));
        ServerMessage.RoundStart replay = a.last(ServerMessage.RoundStart.class);
        assertEquals(1, replay.round());
        assertEquals(1, replay.attempt());
    }

    @Test
    void impossibleReactionIsRejectedAndLosesTheRound() {
        bothReady();
        ServerMessage.RoundStart rs = a.last(ServerMessage.RoundStart.class);
        time.advance(Duration.ofSeconds(18));
        react(1, rs, 250);
        react(2, rs, 40); // modified client
        ServerMessage.AnswerAck ack = b.last(ServerMessage.AnswerAck.class);
        assertFalse(ack.accepted());
        assertEquals("impossible_reaction", ack.reason());
        time.advance(Duration.ofSeconds(10)); // round deadline
        ServerMessage.RoundResult r = b.last(ServerMessage.RoundResult.class);
        assertEquals("opponent", r.winner());
        assertEquals(ReactionJudge.NO_RESULT_SCORE, r.scores().get("you"));
    }

    @Test
    void answersForAnotherRoundOrAfterTheRoundAreRejected() {
        bothReady();
        ServerMessage.RoundStart rs = a.last(ServerMessage.RoundStart.class);
        actor.answer(1, new ClientMessage.Answer(5, 0, JSON.createObjectNode()));
        assertEquals("stale_round", a.last(ServerMessage.AnswerAck.class).reason());
        playReactionRound(200, 300);
        react(2, rs, 150); // round already scored
        assertEquals("stale_round", b.last(ServerMessage.AnswerAck.class).reason());
        assertEquals(1, b.all(ServerMessage.RoundResult.class).size());
    }

    @Test
    void answersDuringCountdownAreRejected() {
        bothReady();
        react(1, a.last(ServerMessage.RoundStart.class), 200);
        assertEquals("early", a.last(ServerMessage.AnswerAck.class).reason());
    }

    @Test
    void disconnectMidRoundThenReconnectReplaysTheRound() {
        bothReady();
        time.advance(Duration.ofSeconds(5));
        actor.disconnected(2, b);
        assertEquals(30_000, a.last(ServerMessage.OpponentDisconnected.class).graceMs());
        time.advance(Duration.ofSeconds(25)); // past the round deadline: frozen, nothing scored
        assertTrue(a.all(ServerMessage.RoundResult.class).isEmpty());

        Inbox b2 = new Inbox();
        actor.reconnected(2, b2);
        assertNotNull(b2.last(ServerMessage.MatchFound.class), "rejoining client gets its match back");
        assertNotNull(a.last(ServerMessage.OpponentReconnected.class));
        ServerMessage.RoundStart replay = b2.last(ServerMessage.RoundStart.class);
        assertEquals(1, replay.attempt());
        assertEquals(replay, a.last(ServerMessage.RoundStart.class));
        time.advance(Duration.ofSeconds(60));
        assertFalse(closed, "no forfeit after reconnecting");
    }

    @Test
    void playerWhoDoesNotReturnForfeitsAndRatingStillApplies() {
        bothReady();
        actor.disconnected(2, b);
        time.advance(Duration.ofSeconds(29));
        assertFalse(closed);
        time.advance(Duration.ofSeconds(2));
        assertEquals("forfeit", a.last(ServerMessage.MatchOver.class).reason());
        assertEquals(ALICE.id(), saved.get(0).winner());
    }

    @Test
    void staleSocketClosingLateDoesNotDisconnectTheNewOne() {
        bothReady();
        Inbox b2 = new Inbox();
        actor.reconnected(2, b2); // e.g. a second tab took over
        actor.disconnected(2, b); // the old socket's close arrives afterwards
        assertTrue(a.all(ServerMessage.OpponentDisconnected.class).isEmpty());
    }

    @Test
    void quitForfeitsImmediately() {
        bothReady();
        actor.quit(1);
        assertEquals("you", b.last(ServerMessage.MatchOver.class).winner());
        assertEquals(BOB.id(), saved.get(0).winner());
    }

    @Test
    void notReadyInTimeForfeitsOrAbandons() {
        actor.ready(1);
        time.advance(Duration.ofSeconds(21));
        assertEquals("forfeit", a.last(ServerMessage.MatchOver.class).reason());
        assertEquals(ALICE.id(), saved.get(0).winner());

        setUp(); // fresh match where nobody readies
        time.advance(Duration.ofSeconds(21));
        assertTrue(saved.isEmpty(), "abandoned matches don't change ratings");
        assertEquals("match_abandoned", a.last(ServerMessage.Error.class).code());
        assertTrue(closed);
    }

    @Test
    void refreshingRepeatedlyCannotRerollRoundsForever() {
        bothReady();
        for (int i = 0; i < MatchActor.MAX_REPLAYS; i++) {
            actor.disconnected(2, b);
            b = new Inbox();
            actor.reconnected(2, b);
        }
        int attemptBefore = a.last(ServerMessage.RoundStart.class).attempt();
        actor.disconnected(2, b);
        b = new Inbox();
        actor.reconnected(2, b);
        assertEquals(attemptBefore, b.last(ServerMessage.RoundStart.class).attempt(), "rejoined the same attempt, no new puzzle");
        assertEquals(attemptBefore, a.last(ServerMessage.RoundStart.class).attempt());
    }
}
