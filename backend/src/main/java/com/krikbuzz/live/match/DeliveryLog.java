package com.krikbuzz.live.match;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/** Bounded reads of the same immutable JSONB events used by REST. No open cursor during socket I/O. */
@Repository
public class DeliveryLog {
    public record Frame(long seq, String payload) {}

    private final JdbcTemplate db;

    public DeliveryLog(JdbcTemplate db) {
        this.db = db;
    }

    public Optional<Long> latest(String matchId) {
        return db.query("SELECT last_seq FROM krikbuzz.matches WHERE id = ?",
                (row, n) -> row.getLong(1), matchId).stream().findFirst();
    }

    public List<Frame> page(String matchId, long after, long through) {
        return db.query("""
                SELECT seq, event FROM krikbuzz.deliveries
                WHERE match_id = ? AND seq > ? AND seq <= ? ORDER BY seq LIMIT 64
                """, (row, n) -> new Frame(row.getLong(1), row.getString(2)), matchId, after, through);
    }
}
