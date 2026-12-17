# duel-server

The ranked server for [Duel](https://playduel.github.io), a 1v1 minigame
website. Friend matches run peer-to-peer in the browser. **Ranked** matches run
here: the server pairs strangers by rating, referees every round from the
players' raw inputs, and keeps Elo ratings and a leaderboard. Ranked uses five
of the site's games: Reaction, Quick Math, Target Tap, Anagrams and Memory
Sequence.

Play it: [playduel.github.io](https://playduel.github.io) → Ranked.

Java 21 · Spring Boot 3 · plain WebSockets · PostgreSQL · Flyway · JUnit 5 +
Testcontainers · Docker · k6 · GitHub Actions

![CI](https://github.com/esuhail/duel-server/actions/workflows/ci.yml/badge.svg)

## Why a server at all

In a friend match the host's browser runs the match and each browser reports
its own score. That's fine between friends and impossible to trust between
strangers: anyone can open dev tools and send `score: 9999`. Ranked play moves
the referee to a machine neither player controls.

| | Friend match (peer-to-peer) | Ranked (this server) |
|---|---|---|
| Who runs the rules | Host's browser | Server |
| What clients send | Their score | Their raw answers (each word, each solved problem, each tap time) |
| Who picks the puzzle seed | Host | Server, from a CSPRNG, revealed at round start |
| Cheating | Host can do anything | Bounded (see [Anti-cheat](#anti-cheat-and-its-limits)) |
| Cost | Free, no backend | A server to run, a database to back up |
| Latency | Direct between players | Client → server → client |

## Architecture

```mermaid
flowchart LR
  subgraph Browser["Browser (GitHub Pages)"]
    UI[Ranked screen] --> RC[RankedClient<br/>JSON over WSS]
  end
  RC -- "wss://…/ws?token=JWT" --> Caddy[Caddy<br/>TLS + proxy]
  UI -- "POST /guest, GET /leaderboard" --> Caddy
  subgraph Server["duel-server (Spring Boot, one JVM)"]
    H[RankedSocketHandler<br/>auth · validate · route]
    MM[Matchmaker<br/>Elo window, 250 ms tick]
    REG[MatchRegistry]
    A1[MatchActor 1<br/>mailbox]
    A2[MatchActor 2<br/>mailbox]
    J[Judges<br/>regenerate puzzle from seed]
    R[MatchResultService<br/>one transaction]
    H --> MM --> REG --> A1 & A2
    H --> REG
    A1 & A2 --> J
    A1 & A2 --> R
  end
  Caddy --> H
  R --> PG[(PostgreSQL<br/>players · matches · rounds)]
```

A ranked match, end to end:

1. `POST /guest {nickname}` creates a player and returns a signed token (JWT). No passwords.
2. The browser opens `wss://…/ws?token=…`. The token is checked **during the handshake**, so an unauthenticated client never gets a socket.
3. `queueJoin` → the matchmaker pairs two players whose ratings are within ±100, widening to ±400 over 30 s.
4. The server creates a **match actor**, picks a random seed, and sends both players `roundStart {gameId, seed, startAt}`.
5. Each client builds the same puzzle from the seed and streams its actions (`answer`). The server regenerates the puzzle and scores every action itself.
6. When both players finish or time runs out, the server decides the round. First to 2 round wins (best of 3) takes the match.
7. The result and both Elo updates are written in **one database transaction**.

## Design decisions

**The rules are a pure function, shared with the frontend.** The frontend
already had the match logic as a reducer: `(state, event) → state` with no I/O,
clocks, or randomness. It's ported to Java ([`Match.java`](src/main/java/io/github/esuhail/duel/match/Match.java))
with the same structure, so it's unit-tested exhaustively without sockets or
threads, and the server-specific parts (timers, sockets, judges) sit around it
in the actor.

**Identical puzzles in two languages, enforced by shared test vectors.** Both
players, and the server, must get byte-identical puzzles from a seed. The RNG
(mulberry32, 32-bit integer math) and the five generators are ported from
TypeScript. The frontend writes `ranked-vectors.json` (seeds → expected
numbers, game orders and puzzles, plus a hash of the anagram dictionary) and
**both** test suites check it, so if either side changes behavior, its own CI
fails. Porting details that matter: JS numbers are unsigned 32-bit after `>>> 0`
while Java's `int` is signed, so seeds cross the API as `long`; `deriveSeed`
refuses non-integer numbers because JS prints `1.0` as `"1"` and Java as `"1.0"`.

**Concurrency: one actor per match, no shared mutable state between matches.**
Each match owns its state and processes events (player messages, disconnects,
timer firings) one at a time through a serial mailbox
([`SerialExecutor`](src/main/java/io/github/esuhail/duel/referee/SerialExecutor.java)).
So the game logic has no locks and no races: two answers arriving at once from
two socket threads are simply queued. Matches don't share state, so they run in
parallel across cores without contention.
- *Why not a lock per match?* It would work too, but every method would have
  to remember to take it, including timer callbacks. A mailbox makes "one at a
  time" structural rather than a convention.
- *Why not a thread per match?* A match spends almost all its time waiting
  (countdowns, 30-60 s rounds). A mailbox only holds a thread while it has
  messages, and the backing pool uses **Java 21 virtual threads**, so the one
  blocking call (saving the result to Postgres) doesn't hold an OS thread.
- Timers (countdown, round deadline, reconnect grace) are tasks on one shared
  scheduler thread that just post an event into the right mailbox. Stale timers
  check the round/attempt they were scheduled for and do nothing.
- Sends are thread-safe via Spring's `ConcurrentWebSocketSessionDecorator`, which
  also closes a client that stops reading instead of letting it back up a match.

**Ratings: Elo, K = 32, in one transaction with row locks.** The transaction
locks both players' rows (`SELECT … FOR UPDATE`, always in id order to rule out
deadlocks), reads their *current* ratings, writes the match, its rounds and
both ratings, and commits, or does none of it. A test finishes 20 matches for
the same player concurrently and checks no update was lost and rating stayed
zero-sum.

**Plain WebSockets, own JSON protocol, not STOMP.** A client only ever talks to
its own match; there are no topics or broadcast channels for a broker to
manage. A dozen message types validated by hand
([`MessageCodec`](src/main/java/io/github/esuhail/duel/protocol/MessageCodec.java))
were simpler for the browser client and the load-test bots alike.

**Plain SQL (JdbcClient) + Flyway, not JPA.** Three tables and a handful of
queries; the important one (the locking read) reads better as SQL.

**Matchmaking behind an interface.** `Matchmaker` is in-memory (one server,
by design for v1). Running several instances would mean moving the queue to a
shared store, e.g. a Redis sorted set by rating, without touching callers.

## Protocol

Client → server: `queueJoin`, `queueLeave`, `ready`, `answer {round, attempt, payload}`, `quit`, `ping {t0}`

Server → client: `welcome`, `queued`, `matchFound {opponent, rating, bestOf, wins}`,
`roundStart {round, attempt, gameId, seed, startAt, serverNow, durationMs}`,
`answerAck {accepted, reason, score}`, `roundResult {scores, winner, wins}`,
`matchOver {winner, reason, ratingChange, newRating}`, `opponentDisconnected`,
`opponentReconnected`, `error {code}`, `pong {t0, serverNow}`

Messages are written from the receiver's point of view (`"you"` / `"opponent"`).
A tied round is replayed with the same round number, so answers also carry
`attempt`; without it a late answer to the old attempt would count toward the
new one. Answer payloads per game: math `{value}`, anagrams
`{word}`, memory `{colors}`, reaction `{timesMs}`, targets `{hitsMs}`.

REST: `POST /guest`, `GET /leaderboard?limit=50` (max 100), `GET /players/{id}`
(rating, record, last 10 matches), `GET /health` (DB status + live counts).

## Anti-cheat, and its limits

What the server enforces:
- **Scores are never sent by clients.** Quick Math, Anagrams and Memory are
  checked answer by answer against the puzzle regenerated from the seed.
- **The server's clock is the one that counts.** Every action is timestamped
  on arrival relative to the server's `startAt`. Answers before the round starts
  or after it ends are rejected.
- **Rate caps** tolerant of network jitter: at most one math answer per 300 ms
  on average (plus slack), one word per 350 ms, and a memory level can't be
  answered before its playback could have finished.
- **Reaction / Target Tap**: times under 100 ms (anticipation), taps closer
  than 120 ms apart, and results that arrive before the flashes or taps could
  have physically happened (by the server's clock) are rejected. A rejected
  result scores as no result, which loses the round.
- **Isolation**: the target match is looked up from the authenticated player,
  never from anything in the message, so a client can't act in someone else's match.
- **Reconnects can't re-roll rounds**: a drop mid-round replays the round with
  a fresh puzzle at most twice per player per match; after that the round runs
  on without them.

What it can't stop, stated plainly:
- **Reaction and Target Tap timing is measured on the client.** Network jitter
  (tens of ms) is bigger than the thing being measured, so the server bounds it
  but can't verify it. A modified client can claim a believable 180 ms.
- **The seed reaches the client**, so a bot can solve math or memory perfectly.
  The rate caps keep it at human-plausible speed, which is still faster than
  most humans. Real fixes are statistical (flag accounts whose results are
  consistently at the cap) and are out of scope for v1.
- **Guest accounts are cheap**, so a banned cheater can come back. Rate-limiting
  sign-ups per IP raises the cost; it doesn't eliminate it.

## Disconnects

Clients ping every 5 s; a socket silent for 15 s is closed (that catches
"half-open" connections, like a phone that lost signal, which TCP alone may not
notice for minutes). A dropped player has 30 s to reconnect: the opponent sees
`opponentDisconnected`, the round is frozen, and on return the interrupted round
is replayed. If they don't return, they forfeit and the rating change still
applies. A second tab replaces the first connection cleanly.

## Testing

`mvn verify` runs everything; CI runs it on every push.

- **Unit**: Elo math, the matchmaking window, the match rules, each game's judge
  (honest play scores correctly; every cheat is rejected), message validation,
  tokens (forged, tampered, expired).
- **Cross-language vectors**: RNG, game order, round seeds and all five
  generators against `ranked-vectors.json` from the frontend.
- **Match actor**: a manual clock and manual timers drive whole matches
  deterministically: ties, forfeits, ready timeouts, disconnect → reconnect,
  stale sockets, refresh abuse.
- **Integration** (Testcontainers Postgres, real sockets): two bots sign up,
  queue, play a full match, and ratings land in the database and on the
  leaderboard; malformed messages, self-reported scores, impossible times,
  answers for a stale round, and answers from a player in another match are
  all rejected; forged tokens can't open a socket.
- **Concurrency**: 20 matches for one player committed in parallel without
  lost updates.

## Load test

[`loadtest/ranked.js`](loadtest/ranked.js) (k6): bot players that sign up,
queue, and play legal moves at human speed, re-queueing after each match.
Results and how to reproduce them: [`loadtest/README.md`](loadtest/README.md).

## Run it

```sh
docker run -d --name duel-db -p 5432:5432 -e POSTGRES_DB=duel -e POSTGRES_USER=duel -e POSTGRES_PASSWORD=duel postgres:17-alpine
mvn spring-boot:run              # http://localhost:8080/health
mvn verify                       # tests (needs Docker for Testcontainers)
```

Deployment (Oracle Cloud Always Free + Docker Compose + Caddy for HTTPS), and
why that host: [`docs/DEPLOY.md`](docs/DEPLOY.md).

## Out of scope for v1

Passwords and email accounts, friends lists, chat, multiple server instances, mobile apps.
