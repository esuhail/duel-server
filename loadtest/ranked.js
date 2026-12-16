// k6 load test: many bot players queue, get matched, and play ranked matches.
//
//   k6 run -e BASE=https://duel-you.duckdns.org -e BOTS=200 -e DURATION=4m loadtest/ranked.js
//
// The server must allow enough guest sign-ups from one IP for the bots:
// run it with DUEL_GUESTS_PER_HOUR_PER_IP >= BOTS (see loadtest/README.md).
//
// Bots play legal moves (they regenerate puzzles from the seed, like a real
// client), at human speed, so the server does the same work it would for
// real players instead of rejecting junk.
//
// Reported:
//   answer_ack_ms   time from sending an answer to receiving the server's ack:
//                   a full round trip through socket, validation, the match
//                   actor and the judge. p95 is the headline latency number.
//   active_matches  sampled from /health every 2 s (max = peak concurrency)
//   heap_used_mb    JVM heap sampled from /health

import http from "k6/http";
import { check, sleep } from "k6";
import { Counter, Gauge, Trend } from "k6/metrics";
import { WebSocket } from "k6/websockets";
import { setInterval, clearInterval, setTimeout, clearTimeout } from "k6/timers";

const BASE = (__ENV.BASE || "http://localhost:8080").replace(/\/$/, "");
const WS = BASE.replace(/^http/, "ws") + "/ws";
const BOTS = Number(__ENV.BOTS || 200);
const DURATION = __ENV.DURATION || "4m";
const RAMP_S = Number(__ENV.RAMP_S || 60);
const ORIGIN = __ENV.ORIGIN || "http://localhost:5173";

const ackMs = new Trend("answer_ack_ms", true);
const matchesDone = new Counter("matches_completed");
const roundsDone = new Counter("rounds_completed");
const rejected = new Counter("answers_rejected");
const activeMatches = new Gauge("active_matches");
const connections = new Gauge("server_connections");
const heapMb = new Gauge("heap_used_mb");

export const options = {
  setupTimeout: "5m",
  scenarios: {
    players: { executor: "per-vu-iterations", vus: BOTS, iterations: 1, maxDuration: DURATION, exec: "player" },
    monitor: { executor: "constant-vus", vus: 1, duration: DURATION, exec: "monitor" },
  },
  thresholds: {
    answer_ack_ms: ["p(95)<250"],
    checks: ["rate>0.99"],
  },
};

// ---- puzzle generators (ports of the frontend's, same as the server's) ----
function mulberry32(seed) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
function rng(seed) {
  const next = mulberry32(seed);
  const int = (min, max) => min + Math.floor(next() * (max - min + 1));
  return { int, pick: (xs) => xs[int(0, xs.length - 1)] };
}
function mathAnswers(seed) {
  const r = rng(seed);
  const out = [];
  for (let i = 0; i < 150; i++) {
    const level = Math.min(3, Math.floor(i / 8));
    const op = r.pick(level === 0 ? ["+", "-"] : ["+", "-", "x"]);
    if (op === "x") {
      const a = r.int(2, 4 + level * 2);
      const b = r.int(2, 9);
      out.push(a * b);
      continue;
    }
    const max = [10, 20, 50, 99][level];
    let a = r.int(1, max);
    let b = r.int(1, max);
    if (op === "-" && b > a) [a, b] = [b, a];
    out.push(op === "+" ? a + b : a - b);
  }
  return out;
}
const COLORS = ["red", "blue", "yellow", "green"];
function memorySequence(seed) {
  const r = rng(seed);
  return Array.from({ length: 30 }, () => r.pick(COLORS));
}
function reactionDelays(seed) {
  const r = rng(seed);
  return [0, 1, 2].map(() => r.int(1200, 3500));
}
const flashMs = (len) => Math.max(280, 550 - len * 20);

// ---- setup: one guest account per bot ----
export function setup() {
  const tokens = [];
  for (let i = 0; i < BOTS; i++) {
    const res = http.post(`${BASE}/guest`, JSON.stringify({ nickname: `bot_${__ENV.RUN || "lt"}_${i}`.slice(0, 16) }),
      { headers: { "Content-Type": "application/json" } });
    check(res, { "guest created": (r) => r.status === 201 });
    tokens.push(res.json("token"));
  }
  return { tokens };
}

// ---- one bot ----
export function player(data) {
  sleep((RAMP_S * (__VU - 1)) / BOTS); // stagger connections over the ramp-up
  const token = data.tokens[__VU - 1];
  const ws = new WebSocket(`${WS}?token=${encodeURIComponent(token)}`, null, { headers: { Origin: ORIGIN } });
  const pending = []; // send times of unacknowledged answers (acks come back in order)
  let timers = [];
  const clearRound = () => { timers.forEach((t) => { clearInterval(t); clearTimeout(t); }); timers = []; };
  const send = (obj) => ws.send(JSON.stringify(obj));
  const answer = (rs, payload) => {
    pending.push(Date.now());
    send({ type: "answer", round: rs.round, attempt: rs.attempt, payload });
  };

  const play = (rs) => {
    clearRound();
    const startIn = Math.max(0, rs.startAt - rs.serverNow);
    const later = (ms, fn) => timers.push(setTimeout(fn, startIn + ms));
    if (rs.gameId === "math") {
      const answers = mathAnswers(rs.seed);
      let i = 0;
      later(0, () => timers.push(setInterval(() => { if (i < 29) answer(rs, { value: answers[i++] }); }, 1000)));
    } else if (rs.gameId === "anagrams") {
      // Bots don't carry the dictionary: they submit non-words, which the
      // server checks (letters + dictionary) and rejects as a normal miss.
      let n = 0;
      later(0, () => timers.push(setInterval(() => { if (n++ < 40) answer(rs, { word: "zzz" }); }, 1200)));
    } else if (rs.gameId === "memory") {
      const seq = memorySequence(rs.seed);
      let len = 2;
      let at = 0;
      const step = () => {
        at += 700 + len * flashMs(len) * 1.35 + len * 400; // watch, then repeat
        const l = len;
        later(at, () => answer(rs, { colors: seq.slice(0, l) }));
        len++;
        if (len <= 9) step();
      };
      step();
    } else if (rs.gameId === "reaction") {
      const wait = reactionDelays(rs.seed).reduce((a, b) => a + b, 0) + 3 * 250 + 2 * 900 + 500;
      later(wait, () => answer(rs, { timesMs: [200 + __VU % 80, 240, 260] }));
    } else if (rs.gameId === "targets") {
      const hits = Array.from({ length: 15 }, (_, k) => (k + 1) * 550 + (__VU % 40));
      later(hits[14] + 200, () => answer(rs, { hitsMs: hits }));
    }
  };

  ws.onopen = () => {
    send({ type: "queueJoin" });
    timers.push(setInterval(() => send({ type: "ping", t0: Date.now() }), 5000));
  };
  ws.onmessage = (e) => {
    const m = JSON.parse(e.data);
    switch (m.type) {
      case "matchFound": send({ type: "ready" }); break;
      case "roundStart": play(m); break;
      case "answerAck":
        if (pending.length) ackMs.add(Date.now() - pending.shift());
        if (!m.accepted && m.reason !== "letters" && m.reason !== "unknown") rejected.add(1, { reason: m.reason });
        break;
      case "roundResult": roundsDone.add(1); break;
      case "matchOver":
        matchesDone.add(1);
        clearRound();
        timers.push(setTimeout(() => send({ type: "queueJoin" }), 1000 + Math.random() * 2000));
        break;
    }
  };
  ws.onerror = (e) => console.error(`bot ${__VU}: ${e.error}`);
  // End this bot shortly before the scenario does.
  setTimeout(() => { clearRound(); ws.close(); }, durationMs(DURATION) - RAMP_S * 1000 * (__VU - 1) / BOTS - 5000);
}

export function monitor() {
  const res = http.get(`${BASE}/health`);
  if (res.status === 200) {
    activeMatches.add(res.json("activeMatches"));
    connections.add(res.json("connections"));
    heapMb.add(res.json("heapUsedMb"));
  }
  sleep(2);
}

function durationMs(d) {
  const m = /^(\d+)(ms|s|m|h)$/.exec(d);
  const n = Number(m[1]);
  return { ms: 1, s: 1000, m: 60_000, h: 3_600_000 }[m[2]] * n;
}

export function handleSummary(data) {
  const v = (name, stat) => data.metrics[name]?.values?.[stat];
  const lines = [
    `bots: ${BOTS}, duration: ${DURATION}, target: ${BASE}`,
    `answer ack latency: p50 ${v("answer_ack_ms", "med")?.toFixed(1)} ms, p95 ${v("answer_ack_ms", "p(95)")?.toFixed(1)} ms, max ${v("answer_ack_ms", "max")?.toFixed(1)} ms (${v("answer_ack_ms", "count")} answers)`,
    `peak concurrent matches: ${v("active_matches", "max")}, peak connections: ${v("server_connections", "max")}`,
    `peak JVM heap: ${v("heap_used_mb", "max")} MB`,
    `matches completed: ${v("matches_completed", "count")}, rounds completed: ${v("rounds_completed", "count")}`,
    `unexpected rejections: ${v("answers_rejected", "count") ?? 0}`,
  ];
  return {
    stdout: lines.join("\n") + "\n",
    "loadtest/results/summary.json": JSON.stringify(data, null, 2),
    "loadtest/results/summary.txt": lines.join("\n") + "\n",
  };
}
