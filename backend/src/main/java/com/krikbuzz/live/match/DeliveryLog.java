package com.krikbuzz.live.match;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/** Bounded reads of the same immutable JSONB events used by REST. No open cursor during socket I/O. */
@Repository
public class DeliveryLog {
    public record Head(long seq, long leaderboardVersion) {}
    public record Frame(long seq, String payload) {}

    private final JdbcTemplate db;

    public DeliveryLog(JdbcTemplate db) {
        this.db = db;
    }

    public Optional<Long> latest(String matchId) {
        return head(matchId).map(Head::seq);
    }

    public Optional<Head> head(String matchId) {
        return db.query("SELECT last_seq, leaderboard_version FROM krikbuzz.matches WHERE id = ?",
                (row, n) -> new Head(row.getLong(1), row.getLong(2)), matchId).stream().findFirst();
    }

    // Refresh the visible feed after registration, including upgrades missed while offline.
    public List<Frame> recentCommentary(String matchId, long through) {
        return db.query("""
                SELECT seq, jsonb_build_object('type','commentary','matchId',match_id,'seq',seq,
                    'source',source,'text',line)
                FROM krikbuzz.commentary WHERE match_id=? AND seq>? AND seq<=? AND source='AI'
                ORDER BY seq
                """, (r, i) -> new Frame(r.getLong(1), r.getString(2)), matchId, through - 24, through);
    }

    public List<Frame> page(String matchId, long after, long through) {
        return db.query("""
                SELECT seq, event FROM krikbuzz.deliveries
                WHERE match_id = ? AND seq > ? AND seq <= ? ORDER BY seq LIMIT 64
                """, (row, n) -> new Frame(row.getLong(1), row.getString(2)), matchId, after, through);
    }
}
