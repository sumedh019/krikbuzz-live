CREATE TABLE krikbuzz.teams (
    name TEXT PRIMARY KEY
);

CREATE TABLE krikbuzz.players (
    id INTEGER PRIMARY KEY,
    team TEXT NOT NULL REFERENCES krikbuzz.teams,
    position INTEGER NOT NULL CHECK (position BETWEEN 1 AND 11),
    name TEXT NOT NULL,
    UNIQUE (team, position)
);

CREATE TABLE krikbuzz.matches (
    id TEXT PRIMARY KEY,
    home TEXT NOT NULL REFERENCES krikbuzz.teams,
    away TEXT NOT NULL REFERENCES krikbuzz.teams,
    cycle_id BIGINT NOT NULL DEFAULT 1 CHECK (cycle_id > 0),
    last_seq BIGINT NOT NULL DEFAULT 0 CHECK (last_seq >= 0),
    next_due_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (home <> away)
);

CREATE TABLE krikbuzz.innings (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    match_id TEXT NOT NULL REFERENCES krikbuzz.matches,
    cycle_id BIGINT NOT NULL,
    number INTEGER NOT NULL CHECK (number IN (1, 2)),
    batting_team TEXT NOT NULL REFERENCES krikbuzz.teams,
    bowling_team TEXT NOT NULL REFERENCES krikbuzz.teams,
    target INTEGER,
    runs INTEGER NOT NULL DEFAULT 0,
    wickets INTEGER NOT NULL DEFAULT 0 CHECK (wickets BETWEEN 0 AND 10),
    extras INTEGER NOT NULL DEFAULT 0 CHECK (extras BETWEEN 0 AND runs),
    legal_balls INTEGER NOT NULL DEFAULT 0 CHECK (legal_balls BETWEEN 0 AND 120),
    bowler_index INTEGER NOT NULL DEFAULT 0 CHECK (bowler_index BETWEEN 0 AND 4),
    striker_index INTEGER NOT NULL DEFAULT 0,
    non_striker_index INTEGER NOT NULL DEFAULT 1,
    free_hit BOOLEAN NOT NULL DEFAULT FALSE,
    UNIQUE (match_id, cycle_id, number),
    CHECK ((number = 1 AND target IS NULL) OR (number = 2 AND target IS NOT NULL AND target > 0))
);

CREATE TABLE krikbuzz.batting_stats (
    innings_id UUID REFERENCES krikbuzz.innings,
    player_id INTEGER REFERENCES krikbuzz.players,
    runs INTEGER NOT NULL,
    balls INTEGER NOT NULL,
    fours INTEGER NOT NULL,
    sixes INTEGER NOT NULL,
    dismissed BOOLEAN NOT NULL,
    PRIMARY KEY (innings_id, player_id)
);

CREATE TABLE krikbuzz.bowling_stats (
    innings_id UUID REFERENCES krikbuzz.innings,
    player_id INTEGER REFERENCES krikbuzz.players,
    legal_balls INTEGER NOT NULL CHECK (legal_balls BETWEEN 0 AND 24),
    runs INTEGER NOT NULL,
    wickets INTEGER NOT NULL,
    PRIMARY KEY (innings_id, player_id)
);

CREATE TABLE krikbuzz.overs (
    innings_id UUID REFERENCES krikbuzz.innings,
    number INTEGER CHECK (number BETWEEN 1 AND 20),
    attempts INTEGER NOT NULL DEFAULT 0,
    legal_balls INTEGER NOT NULL DEFAULT 0 CHECK (legal_balls BETWEEN 0 AND 6),
    runs INTEGER NOT NULL DEFAULT 0,
    started BOOLEAN GENERATED ALWAYS AS (attempts > 0) STORED,
    completed BOOLEAN GENERATED ALWAYS AS (legal_balls = 6) STORED,
    PRIMARY KEY (innings_id, number)
);

CREATE TABLE krikbuzz.deliveries (
    match_id TEXT REFERENCES krikbuzz.matches,
    seq BIGINT CHECK (seq > 0),
    innings_id UUID NOT NULL,
    over_number INTEGER NOT NULL,
    ball INTEGER NOT NULL CHECK (ball BETWEEN 1 AND 6),
    batter_id INTEGER NOT NULL REFERENCES krikbuzz.players,
    bowler_id INTEGER NOT NULL REFERENCES krikbuzz.players,
    outcome TEXT NOT NULL,
    legal_delivery BOOLEAN NOT NULL,
    free_hit BOOLEAN NOT NULL,
    runs INTEGER NOT NULL,
    extras INTEGER NOT NULL,
    wicket BOOLEAN NOT NULL,
    delivered_at TIMESTAMPTZ NOT NULL,
    event JSONB NOT NULL,
    PRIMARY KEY (match_id, seq),
    FOREIGN KEY (innings_id, over_number) REFERENCES krikbuzz.overs
);
CREATE INDEX deliveries_innings_over ON krikbuzz.deliveries (innings_id, over_number);

-- Independent lock for ordered post-commit application events.
CREATE TABLE krikbuzz.delivery_dispatch (
    match_id TEXT PRIMARY KEY REFERENCES krikbuzz.matches,
    published_seq BIGINT NOT NULL DEFAULT 0
);
