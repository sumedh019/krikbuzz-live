-- One row per ranked fan. Only PENDING -> SETTLED transitions add to this projection.
CREATE TABLE krikbuzz.standings (
    match_id TEXT REFERENCES krikbuzz.matches,
    user_id UUID REFERENCES krikbuzz.users,
    points BIGINT NOT NULL CHECK (points >= 0),
    settled BIGINT NOT NULL CHECK (settled > 0),
    correct BIGINT NOT NULL CHECK (correct BETWEEN 0 AND settled),
    PRIMARY KEY (match_id, user_id)
);

INSERT INTO krikbuzz.standings (match_id, user_id, points, settled, correct)
SELECT match_id, user_id, sum(points), count(*), count(*) FILTER (WHERE bucket = actual_bucket)
FROM krikbuzz.predictions WHERE status = 'SETTLED' GROUP BY match_id, user_id;

CREATE INDEX standings_order ON krikbuzz.standings (match_id, points DESC, correct DESC, user_id);
