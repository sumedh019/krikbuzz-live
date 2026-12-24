package com.krikbuzz.live.prediction;

import com.krikbuzz.live.match.MatchNotFoundException;
import com.krikbuzz.live.match.PredictionWindows;
import com.krikbuzz.live.match.PredictionWindows.Window;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

@Service
class PredictionService {
    record Pick(int innings, int over, String bucket, Long matchCycleId) {}
    record Prediction(UUID id, String matchId, long matchCycleId, int innings, int over,
                      String bucket, String actualBucket, String status, int points,
                      Timestamp submittedAt, Timestamp settledAt) {}
    record State(List<Window> windows, List<Prediction> predictions) {}
    record Entry(long rank, String name, long points, long settled, long correct, boolean mine) {}
    record Board(long version, List<Entry> entries) {}

    private static final String FIELDS = """
            id, match_id, cycle_id AS match_cycle_id, innings, over_number AS "over",
            bucket, actual_bucket, status, points, submitted_at, settled_at
            """;
    private static final DataClassRowMapper<Prediction> MAPPER = DataClassRowMapper.newInstance(Prediction.class);

    private final JdbcTemplate db;
    private final PredictionWindows windows;

    PredictionService(JdbcTemplate db, PredictionWindows windows) {
        this.db = db;
        this.windows = windows;
    }

    @Transactional
    public Prediction submit(String id, UUID user, Pick pick) {
        var target = windows.lockAndRead(id).stream()
                .filter(w -> w.innings() == pick.innings() && w.over() == pick.over())
                .findFirst().orElseThrow(() -> new PredictionConflict("Over locked or unavailable"));
        if (pick.matchCycleId() != null && pick.matchCycleId() != target.matchCycleId()) {
            throw new PredictionConflict("Match cycle has changed");
        }
        return db.query("""
                INSERT INTO krikbuzz.predictions (match_id, user_id, cycle_id, innings, over_number, bucket)
                VALUES (?,?,?,?,?,?) ON CONFLICT (match_id,user_id,cycle_id,innings,over_number) DO NOTHING
                RETURNING
                """ + FIELDS, MAPPER, id, user, target.matchCycleId(), target.innings(), target.over(), pick.bucket())
                .stream().findFirst().orElseThrow(() -> new PredictionConflict("Prediction already submitted"));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public State state(String id, UUID user) {
        var open = windows.read(id);
        if (user == null) return new State(open, List.of());
        // Pending targets are always among the most recent slots in cricket order.
        return new State(open, db.query("SELECT " + FIELDS + """
                FROM krikbuzz.predictions WHERE match_id=? AND user_id=?
                ORDER BY cycle_id DESC, innings DESC, over_number DESC LIMIT 20
                """, MAPPER, id, user));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Board leaderboard(String id, UUID user) {
        long version = db.query("SELECT leaderboard_version FROM krikbuzz.matches WHERE id=?",
                (row, n) -> row.getLong(1), id).stream().findFirst().orElseThrow(MatchNotFoundException::new);
        var entries = db.query("""
                WITH standings AS (
                    SELECT user_id, sum(points) AS points, count(*) AS settled,
                           count(*) FILTER (WHERE bucket=actual_bucket) AS correct
                    FROM krikbuzz.predictions WHERE match_id=? AND status='SETTLED' GROUP BY user_id
                )
                SELECT row_number() OVER (ORDER BY points DESC, correct DESC, user_id) AS rank,
                       u.name, points, settled, correct, coalesce(user_id=?::uuid, false) AS mine
                FROM standings JOIN krikbuzz.users u ON u.id=user_id ORDER BY rank
                """, DataClassRowMapper.newInstance(Entry.class), id, user);
        return new Board(version, entries);
    }
}
