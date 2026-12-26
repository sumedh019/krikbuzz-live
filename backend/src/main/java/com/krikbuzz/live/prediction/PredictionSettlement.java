package com.krikbuzz.live.prediction;

import com.krikbuzz.live.match.BallEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Runs after MatchStore.save, under the scoring transaction's match lock. */
@Service
public class PredictionSettlement {
    private final JdbcTemplate db;

    PredictionSettlement(JdbcTemplate db) {
        this.db = db;
    }

    static String bucket(int runs) {
        return runs <= 5 ? "0-5" : runs <= 10 ? "6-10" : "11+";
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void finish(BallEvent ball) {
        boolean terminal = ball.scoreboard().inningsComplete();
        if (!terminal && !(ball.legalDelivery() && ball.ball() == 6)) return;

        var totals = db.query("""
                SELECT runs FROM krikbuzz.overs WHERE innings_id=? AND number=? AND completed
                """, (row, n) -> row.getInt(1), ball.inningsId(), ball.over());
        if (!totals.isEmpty()) {
            String actual = bucket(totals.getFirst());
            // With three ordered buckets every distinct pair involving the middle is adjacent.
            int settled = db.update("""
                    WITH scored AS (
                      UPDATE krikbuzz.predictions SET status='SETTLED', settled_at=clock_timestamp(),
                      actual_bucket=?, points=CASE WHEN bucket=? THEN 10
                          WHEN bucket='6-10' OR ?='6-10' THEN 3 ELSE 0 END
                      WHERE match_id=? AND cycle_id=? AND innings=? AND over_number=? AND status='PENDING'
                      RETURNING match_id, user_id, points, (bucket=actual_bucket)::int AS correct
                    )
                    INSERT INTO krikbuzz.standings AS s (match_id, user_id, points, settled, correct)
                    SELECT match_id, user_id, points, 1, correct FROM scored
                    ON CONFLICT (match_id, user_id) DO UPDATE SET
                      points=s.points+excluded.points, settled=s.settled+1, correct=s.correct+excluded.correct
                    """, actual, actual, actual, ball.matchId(), ball.matchCycleId(), ball.innings(), ball.over());
            if (settled > 0) {
                db.update("""
                        UPDATE krikbuzz.matches SET leaderboard_version=leaderboard_version+1 WHERE id=?
                        """, ball.matchId());
            }
        }
        if (terminal) {
            db.update("""
                    UPDATE krikbuzz.predictions SET status='VOID', settled_at=clock_timestamp()
                    WHERE match_id=? AND cycle_id=? AND innings=? AND over_number>=? AND status='PENDING'
                    """, ball.matchId(), ball.matchCycleId(), ball.innings(), ball.over());
        }
    }
}
