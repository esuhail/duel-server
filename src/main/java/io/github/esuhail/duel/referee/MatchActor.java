package io.github.esuhail.duel.referee;

import io.github.esuhail.duel.match.Match;
import io.github.esuhail.duel.match.Match.EndReason;
import io.github.esuhail.duel.match.Match.MatchState;
import io.github.esuhail.duel.match.Match.Phase;
import io.github.esuhail.duel.match.Match.RoundResult;
import io.github.esuhail.duel.match.Match.Slot;
import io.github.esuhail.duel.persistence.MatchRepository.RoundRow;
import io.github.esuhail.duel.protocol.ClientMessage;
import io.github.esuhail.duel.protocol.ServerMessage;
import io.github.esuhail.duel.rating.MatchResultService.FinishedMatch;
import io.github.esuhail.duel.rating.MatchResultService.RatingChange;
import io.github.esuhail.duel.referee.judge.Judge;
import io.github.esuhail.duel.referee.judge.Judge.Verdict;
import io.github.esuhail.duel.referee.judge.RankedGames;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One live ranked match: the referee.
 *
 * Concurrency model: every input (a player's message, a disconnect, a timer
 * firing) is posted to this match's {@link SerialExecutor} mailbox and handled
 * one at a time. So all the fields below are only ever touched by one thread at
 * a time, and there are no locks in the game logic. Matches share nothing
 * mutable with each other, so they scale across cores without contention.
 *
 * The rules themselves are the pure {@link Match} reducer; this class adds
 * what the reducer deliberately leaves out: clocks, timers, judges, sockets.
 */
public final class MatchActor {
    private static final Logger log = LoggerFactory.getLogger(MatchActor.class);
    /** A player may drop mid-round and get the round replayed this many times per match. Beyond that, the round runs on without them, so refreshing can't be used to re-roll a bad round. */
    static final int MAX_REPLAYS = 2;

    public record PlayerInfo(long id, String nickname, int rating) {}

    public record Settings(int bestOf, List<String> games, Duration countdown, Duration betweenRounds,
                           Duration readyTimeout, Duration reconnectGrace) {}

    /** What happens when the match ends: persistence + cleanup, supplied by the registry. */
    public interface Hooks {
        RatingChange record(FinishedMatch match);

        void closed(MatchActor actor);
    }

    private final UUID id;
    private final Map<Slot, PlayerInfo> players = new EnumMap<>(Slot.class);
    private final Map<Slot, PlayerChannel> channels = new EnumMap<>(Slot.class);
    private final Map<Slot, Boolean> ready = new EnumMap<>(Slot.class);
    private final Map<Slot, Judge> judges = new EnumMap<>(Slot.class);
    private final Map<Slot, Timers.Handle> forfeitTimers = new EnumMap<>(Slot.class);
    private final Map<Slot, Integer> replaysUsed = new EnumMap<>(Slot.class);
    private final Map<String, Long> seeds = new HashMap<>(); // "round/attempt" -> seed, for persistence
    private final Settings settings;
    private final Clock clock;
    private final SerialExecutor mailbox;
    private final Timers timers;
    private final Hooks hooks;
    private final OffsetDateTime startedAt;

    private MatchState state;
    private long roundStartAt; // epoch ms of the current round's startAt
    private Timers.Handle readyTimer, goTimer, deadlineTimer, nextRoundTimer;
    private boolean over;

    public MatchActor(UUID id, PlayerInfo a, PlayerInfo b, PlayerChannel channelA, PlayerChannel channelB, long matchSeed,
                      Settings settings, Clock clock, Executor executor, Timers timers, Hooks hooks) {
        this.id = id;
        this.settings = settings;
        this.clock = clock;
        this.mailbox = new SerialExecutor(executor);
        this.timers = timers;
        this.hooks = hooks;
        this.startedAt = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
        players.put(Slot.A, a);
        players.put(Slot.B, b);
        channels.put(Slot.A, channelA);
        channels.put(Slot.B, channelB);
        for (Slot s : Slot.values()) {
            ready.put(s, false);
            replaysUsed.put(s, 0);
        }
        state = Match.create(settings.bestOf(), matchSeed, RankedGames.rules(settings.games()));
    }

    public UUID id() { return id; }

    public List<Long> playerIds() { return List.of(players.get(Slot.A).id(), players.get(Slot.B).id()); }

    // ---------------------------------------------------------------- inputs
    // Public methods only enqueue. They may be called from any thread.

    public void start() { post(this::doStart); }

    public void ready(long playerId) { post(() -> doReady(slotOf(playerId))); }

    public void answer(long playerId, ClientMessage.Answer a) { post(() -> doAnswer(slotOf(playerId), a)); }

    public void quit(long playerId) { post(() -> forfeit(slotOf(playerId))); }

    /** Only acts if {@code channel} is still the player's current one (a stale socket closing late is ignored). */
    public void disconnected(long playerId, PlayerChannel channel) { post(() -> doDisconnect(slotOf(playerId), channel)); }

    public void reconnected(long playerId, PlayerChannel channel) { post(() -> doReconnect(slotOf(playerId), channel)); }

    private void post(Runnable r) {
        mailbox.execute(() -> {
            if (!over) r.run();
        });
    }

    /** Timer callbacks re-enter through the mailbox too, so they never race with message handling. */
    private Timers.Handle after(Duration d, Runnable r) {
        return timers.schedule(d, () -> post(r));
    }

    private Slot slotOf(long playerId) {
        if (players.get(Slot.A).id() == playerId) return Slot.A;
        if (players.get(Slot.B).id() == playerId) return Slot.B;
        throw new IllegalArgumentException("player " + playerId + " is not in match " + id);
    }

    // ---------------------------------------------------------------- handlers

    private void doStart() {
        for (Slot s : Slot.values()) send(s, matchFound(s));
        readyTimer = after(settings.readyTimeout(), this::onReadyTimeout);
    }

    private void doReady(Slot s) {
        ready.put(s, true);
        if (state.phase() == Phase.WAITING && ready.get(Slot.A) && ready.get(Slot.B)) {
            cancel(readyTimer);
            beginRound();
        }
    }

    private void onReadyTimeout() {
        if (state.phase() != Phase.WAITING) return;
        boolean a = ready.get(Slot.A), b = ready.get(Slot.B);
        if (a && !b) forfeit(Slot.B);
        else if (b && !a) forfeit(Slot.A);
        else abandon(); // neither showed up: no result, no rating change
    }

    private void beginRound() {
        cancel(nextRoundTimer);
        long startAt = clock.millis() + settings.countdown().toMillis();
        Match.RoundStart rs = Match.nextRoundStart(state, startAt);
        if (rs == null) return; // someone is disconnected; reconnect resumes
        state = Match.reduce(state, rs);
        roundStartAt = startAt;
        seeds.put(rs.round() + "/" + rs.attempt(), rs.seed());
        for (Slot s : Slot.values()) judges.put(s, RankedGames.newJudge(rs.gameId(), rs.seed()));
        long duration = judges.get(Slot.A).durationMs();
        for (Slot s : Slot.values()) {
            send(s, new ServerMessage.RoundStart(rs.round(), rs.attempt(), rs.gameId(), rs.seed(), startAt, clock.millis(), duration));
        }
        cancel(goTimer);
        cancel(deadlineTimer);
        int round = rs.round(), attempt = rs.attempt();
        goTimer = after(settings.countdown(), () -> {
            if (isCurrent(round, attempt)) state = Match.reduce(state, new Match.Go());
        });
        deadlineTimer = after(settings.countdown().plusMillis(duration + Judge.LATE_GRACE_MS), () -> {
            if (isCurrent(round, attempt)) endRound();
        });
    }

    private boolean isCurrent(int round, int attempt) {
        return (state.phase() == Phase.COUNTDOWN || state.phase() == Phase.PLAYING)
                && state.current() != null && state.current().round() == round && state.current().attempt() == attempt;
    }

    private void doAnswer(Slot s, ClientMessage.Answer a) {
        if (!isCurrent(a.round(), a.attempt())) {
            send(s, new ServerMessage.AnswerAck(a.round(), a.attempt(), false, "stale_round", null));
            return;
        }
        long elapsed = clock.millis() - roundStartAt;
        Judge judge = judges.get(s);
        Verdict v = elapsed < 0 ? Verdict.reject("early") : RankedGames.submit(judge, a.payload(), elapsed);
        if (!v.accepted() && isSuspicious(v.reason())) {
            log.warn("match {} player {} rejected answer: {}", id, players.get(s).id(), v.reason());
        }
        send(s, new ServerMessage.AnswerAck(a.round(), a.attempt(), v.accepted(), v.reason(), judge.score()));
        if (judges.get(Slot.A).finished() && judges.get(Slot.B).finished()) endRound();
    }

    /** Reasons that only a modified client can trigger (as opposed to e.g. a misspelled word). */
    private static boolean isSuspicious(String reason) {
        return switch (reason) {
            case "too_fast", "impossible_reaction", "impossible_tap", "too_early", "wrong_answer", "bad_payload" -> true;
            default -> false;
        };
    }

    private void endRound() {
        cancel(deadlineTimer);
        var cur = state.current();
        state = Match.reduce(state, new Match.Score(Slot.A, cur.round(), cur.attempt(), judges.get(Slot.A).score()));
        state = Match.reduce(state, new Match.Score(Slot.B, cur.round(), cur.attempt(), judges.get(Slot.B).score()));
        RoundResult r = state.history().get(state.history().size() - 1);
        for (Slot s : Slot.values()) {
            send(s, new ServerMessage.RoundResult(r.round(), r.attempt(), r.gameId(),
                    perspective(s, r.scoreA(), r.scoreB()), r.winner() == null ? null : (r.winner() == s ? "you" : "opponent"),
                    perspective(s, state.winsA(), state.winsB())));
        }
        if (state.winner() != null) {
            state = Match.reduce(state, new Match.MatchOverEvent());
            finish();
        } else {
            nextRoundTimer = after(settings.betweenRounds(), this::beginRound);
        }
    }

    private void doDisconnect(Slot s, PlayerChannel channel) {
        if (channels.get(s) != channel) return;
        channels.put(s, null);
        state = Match.reduce(state, new Match.Connection(s, false));
        send(s.other(), new ServerMessage.OpponentDisconnected(settings.reconnectGrace().toMillis()));
        boolean midRound = state.phase() == Phase.COUNTDOWN || state.phase() == Phase.PLAYING;
        if (midRound && replaysUsed.get(s) < MAX_REPLAYS) {
            cancel(deadlineTimer); // freeze: this round will be replayed when they return
        }
        forfeitTimers.put(s, after(settings.reconnectGrace(), () -> forfeit(s)));
    }

    private void doReconnect(Slot s, PlayerChannel channel) {
        boolean wasConnected = channels.get(s) != null;
        channels.put(s, channel);
        cancel(forfeitTimers.remove(s));
        state = Match.reduce(state, new Match.Connection(s, true));
        send(s, matchFound(s));
        if (!wasConnected) send(s.other(), new ServerMessage.OpponentReconnected());
        if (channels.get(s.other()) == null) return; // wait for the other player too

        switch (state.phase()) {
            case WAITING -> { } // client sends "ready" again after matchFound
            case COUNTDOWN, PLAYING -> {
                if (replaysUsed.get(s) < MAX_REPLAYS) {
                    replaysUsed.merge(s, 1, Integer::sum);
                    beginRound(); // replay the interrupted round with a fresh seed
                } else {
                    // Out of replays: rejoin the round in progress with the time left.
                    var cur = state.current();
                    // (The deadline kept running while they were away, see doDisconnect.)
                    send(s, new ServerMessage.RoundStart(cur.round(), cur.attempt(), cur.gameId(), cur.seed(),
                            roundStartAt, clock.millis(), judges.get(s).durationMs()));
                }
            }
            case ROUND_RESULT -> {
                // The between-rounds timer may already have fired while they were away (and done nothing).
                cancel(nextRoundTimer);
                nextRoundTimer = after(settings.betweenRounds(), this::beginRound);
            }
            case MATCH_OVER -> { }
        }
    }

    private void forfeit(Slot s) {
        if (state.phase() == Phase.MATCH_OVER) return;
        state = Match.reduce(state, new Match.Forfeit(s));
        finish();
    }

    // ---------------------------------------------------------------- endings

    private void finish() {
        over = true;
        cancelAll();
        Slot winner = state.winner();
        String reason = state.endReason() == EndReason.FORFEIT ? "forfeit" : "wins";
        RatingChange rc;
        try {
            rc = hooks.record(new FinishedMatch(id, players.get(Slot.A).id(), players.get(Slot.B).id(),
                    players.get(winner).id(), reason, startedAt, OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC),
                    roundRows()));
        } catch (RuntimeException e) {
            // The match result is still shown; the rating update is lost. Logged loudly for follow-up.
            log.error("failed to save match {}", id, e);
            rc = null;
        }
        for (Slot s : Slot.values()) {
            boolean won = s == winner;
            int change = rc == null ? 0 : (won ? rc.change() : -rc.change());
            int newRating = rc == null ? players.get(s).rating() : (won ? rc.winnerRating() : rc.loserRating());
            send(s, new ServerMessage.MatchOver(won ? "you" : "opponent", reason, change, newRating));
        }
        hooks.closed(this);
    }

    private void abandon() {
        over = true;
        cancelAll();
        for (Slot s : Slot.values()) send(s, new ServerMessage.Error("match_abandoned", "Neither player was ready."));
        hooks.closed(this);
    }

    private List<RoundRow> roundRows() {
        List<RoundRow> rows = new ArrayList<>();
        for (RoundResult r : state.history()) {
            Long winnerId = r.winner() == null ? null : players.get(r.winner()).id();
            rows.add(new RoundRow(r.round(), r.attempt(), r.gameId(), seeds.get(r.round() + "/" + r.attempt()),
                    r.scoreA(), r.scoreB(), winnerId));
        }
        return rows;
    }

    // ---------------------------------------------------------------- helpers

    private ServerMessage.MatchFound matchFound(Slot s) {
        PlayerInfo opp = players.get(s.other());
        return new ServerMessage.MatchFound(id.toString(), new ServerMessage.Opponent(opp.id(), opp.nickname(), opp.rating()),
                players.get(s).rating(), settings.bestOf(), perspective(s, state.winsA(), state.winsB()));
    }

    private static Map<String, Integer> perspective(Slot s, int a, int b) {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("you", s == Slot.A ? a : b);
        m.put("opponent", s == Slot.A ? b : a);
        return m;
    }

    private void send(Slot s, ServerMessage m) {
        PlayerChannel c = channels.get(s);
        if (c != null) c.send(m);
    }

    private void cancelAll() {
        for (Timers.Handle h : new Timers.Handle[] {readyTimer, goTimer, deadlineTimer, nextRoundTimer}) cancel(h);
        forfeitTimers.values().forEach(this::cancel);
        forfeitTimers.clear();
    }

    private void cancel(Timers.Handle h) {
        if (h != null) h.cancel();
    }

    /** For tests and metrics: a snapshot read through the mailbox, so it's consistent. */
    public <T> void inspect(Function<MatchState, T> f, java.util.function.Consumer<T> out) {
        mailbox.execute(() -> out.accept(f.apply(state)));
    }
}
