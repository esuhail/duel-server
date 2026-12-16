-- Flyway runs each V<n>__*.sql once, in order, and records it in
-- flyway_schema_history. Schema changes are new files, never edits to old ones,
-- so every environment (laptop, CI, production) reaches the same schema the same way.

CREATE TABLE players (
    id         BIGSERIAL PRIMARY KEY,
    nickname   VARCHAR(16)  NOT NULL,
    rating     INT          NOT NULL DEFAULT 1000,
    games      INT          NOT NULL DEFAULT 0,
    wins       INT          NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CHECK (games >= 0 AND wins >= 0 AND wins <= games)
);

-- Leaderboard: ORDER BY rating DESC over players who have played.
CREATE INDEX players_leaderboard ON players (rating DESC, id) WHERE games > 0;

CREATE TABLE matches (
    id            UUID PRIMARY KEY,
    player_a      BIGINT      NOT NULL REFERENCES players (id),
    player_b      BIGINT      NOT NULL REFERENCES players (id),
    winner        BIGINT      NOT NULL REFERENCES players (id),
    rating_change INT         NOT NULL,
    end_reason    VARCHAR(16) NOT NULL,
    started_at    TIMESTAMPTZ NOT NULL,
    ended_at      TIMESTAMPTZ NOT NULL,
    CHECK (player_a <> player_b),
    CHECK (winner IN (player_a, player_b))
);

-- A player's recent matches, from either side.
CREATE INDEX matches_player_a ON matches (player_a, ended_at DESC);
CREATE INDEX matches_player_b ON matches (player_b, ended_at DESC);

CREATE TABLE rounds (
    match_id UUID        NOT NULL REFERENCES matches (id) ON DELETE CASCADE,
    n        INT         NOT NULL,
    attempt  INT         NOT NULL,  -- ties replay a round, so (n, attempt) is the key
    game_id  VARCHAR(16) NOT NULL,
    seed     BIGINT      NOT NULL,
    score_a  INT         NOT NULL,
    score_b  INT         NOT NULL,
    winner   BIGINT      REFERENCES players (id),  -- NULL = tie
    PRIMARY KEY (match_id, n, attempt)
);
