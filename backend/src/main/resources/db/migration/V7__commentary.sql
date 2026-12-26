-- Each new delivery reserves one durable work item with its immediately usable fallback.
CREATE TABLE krikbuzz.commentary (
    match_id TEXT,
    seq BIGINT,
    line VARCHAR(240) NOT NULL,
    source TEXT NOT NULL DEFAULT 'FALLBACK' CHECK (source IN ('FALLBACK','AI')),
    available_at TIMESTAMPTZ DEFAULT clock_timestamp(),
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 2),
    PRIMARY KEY (match_id, seq),
    FOREIGN KEY (match_id, seq) REFERENCES krikbuzz.deliveries
);
CREATE INDEX commentary_pending ON krikbuzz.commentary(available_at) WHERE available_at IS NOT NULL;

-- Separate application budgets persist across restarts. No prompts or responses are stored here.
CREATE TABLE krikbuzz.ai_usage (
    feature TEXT PRIMARY KEY,
    minute_start TIMESTAMPTZ NOT NULL,
    minute_count INT NOT NULL,
    day_start TIMESTAMPTZ NOT NULL,
    day_count INT NOT NULL
);
CREATE TABLE krikbuzz.ask_limits (
    user_id UUID PRIMARY KEY REFERENCES krikbuzz.users ON DELETE CASCADE,
    next_at TIMESTAMPTZ NOT NULL
);
