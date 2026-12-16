# Load test

`ranked.js` is a [k6](https://k6.io) script. Each virtual user is one bot
player: it signs up as a guest, opens a WebSocket, queues, plays every round of
its matches with legal moves at human speed, and re-queues when a match ends.

## Run against the deployed server

1. Temporarily allow the bots' sign-ups from your IP. On the server, add
   `DUEL_GUESTS_PER_HOUR_PER_IP=100000` to `.env` and `docker compose up -d app`.
   Remove it afterwards.
2. From your own machine (not the server, so the bots don't steal its CPU):
   ```sh
   k6 run -e BASE=https://duel-<you>.duckdns.org -e ORIGIN=https://playduel.github.io \
          -e BOTS=200 -e DURATION=5m loadtest/ranked.js
   ```
3. Meanwhile on the server, record memory: `docker stats --no-stream` every minute.
4. Increase `BOTS` (200, 500, 1000...) until p95 latency or errors climb. That knee
   is the capacity figure worth reporting.

## What the numbers mean

- **answer_ack_ms p95**: 95% of answers were acknowledged faster than this. It's a
  full round trip: network, JSON validation, the match actor's mailbox, the
  judge. Measured from the bot's machine, so it includes network latency.
- **peak concurrent matches**: max `activeMatches` from `/health` during the run.
- **heap / RSS**: JVM heap from `/health`; container memory from `docker stats`.

Record the setup next to the numbers (VM shape, bots, duration, where the bots
ran). A number without its setup isn't worth putting on a resume.

## Results

| Date | Where | Bots | Peak matches | p95 ack | Peak heap | Notes |
|---|---|---|---|---|---|---|
| _pending_ | Oracle A1, 2 OCPU / 12 GB | | | | | bots run from a separate machine |
| 2026-12-16 | GitHub Actions runner (CI baseline) | 200 | 98 | 1 ms | 56 MB (RSS 237 MB) | server + bots on one 4-vCPU runner, localhost network, 3 min, 2,245 answers, 0 unexpected rejections |

The "Load test" GitHub Actions workflow runs the same script on a CI runner
(server and bots on one 4-vCPU machine). Use it to catch performance
regressions; don't quote it as production capacity.
