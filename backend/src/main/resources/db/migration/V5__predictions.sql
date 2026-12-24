-- Independent of delivery sequence. Incremented once per settlement batch.
ALTER TABLE krikbuzz.matches ADD COLUMN leaderboard_version BIGINT NOT NULL DEFAULT 0;

-- The next innings may not exist yet. Its natural key is reserved by match and cycle.
CREATE TABLE krikbuzz.predictions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES krikbuzz.users,
    match_id TEXT NOT NULL REFERENCES krikbuzz.matches,
    cycle_id BIGINT NOT NULL CHECK (cycle_id > 0),
    innings INTEGER NOT NULL CHECK (innings IN (1, 2)),
    over_number INTEGER NOT NULL CHECK (over_number BETWEEN 1 AND 20),
    bucket TEXT NOT NULL CHECK (bucket IN ('0-5','6-10','11+')),
    actual_bucket TEXT CHECK (actual_bucket IN ('0-5','6-10','11+')),
    status TEXT NOT NULL DEFAULT 'PENDING',
    points INTEGER NOT NULL DEFAULT 0 CHECK (points IN (0,3,10)),
    submitted_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    settled_at TIMESTAMPTZ,
    UNIQUE (match_id, user_id, cycle_id, innings, over_number),
    CHECK (
        (status='PENDING' AND settled_at IS NULL AND actual_bucket IS NULL AND points=0)
        OR (status='VOID' AND settled_at IS NOT NULL AND actual_bucket IS NULL AND points=0)
        OR (status='SETTLED' AND settled_at IS NOT NULL AND actual_bucket IS NOT NULL)
    )
);

CREATE INDEX predictions_pending ON krikbuzz.predictions (match_id, cycle_id, innings, over_number)
    WHERE status='PENDING';
