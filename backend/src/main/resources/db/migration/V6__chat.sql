-- A separate counter serializes accepted messages without taking the simulator's match lock.
CREATE TABLE krikbuzz.chat_heads (
    match_id TEXT PRIMARY KEY REFERENCES krikbuzz.matches,
    last_id BIGINT NOT NULL CHECK (last_id > 0)
);

CREATE TABLE krikbuzz.chat_messages (
    match_id TEXT REFERENCES krikbuzz.chat_heads,
    id BIGINT CHECK (id > 0),
    user_id UUID NOT NULL REFERENCES krikbuzz.users,
    name VARCHAR(100) NOT NULL,
    body VARCHAR(500) NOT NULL CHECK (btrim(body) <> ''),
    sent_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (match_id, id)
);

-- No message content, provider decisions or tokens. At most five rows per user.
CREATE TABLE krikbuzz.chat_attempts (
    user_id UUID NOT NULL REFERENCES krikbuzz.users ON DELETE CASCADE,
    attempted_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX chat_attempts_window ON krikbuzz.chat_attempts(user_id, attempted_at);
