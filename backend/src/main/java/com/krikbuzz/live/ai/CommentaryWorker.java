package com.krikbuzz.live.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.match.BallEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CommentaryWorker {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final AiProvider provider;
    private final AiBudget budget;
    private final ApplicationEventPublisher events;

    CommentaryWorker(JdbcTemplate db, ObjectMapper json, AiProvider provider, AiBudget budget,
                     ApplicationEventPublisher events) {
        this.db = db;
        this.json = json;
        this.provider = provider;
        this.budget = budget;
        this.events = events;
    }

    private record Job(String matchId, long seq, String fallback, int attempt, boolean fresh, String event) {}

    // Both claim and completion are single autocommit statements. No connection spans the model call.
    @Transactional(propagation = Propagation.NEVER)
    public void processOne() {
        var jobs = db.query("""
                WITH next AS (
                    SELECT match_id, seq FROM krikbuzz.commentary
                    WHERE available_at <= now() AND attempts < 2
                    ORDER BY available_at LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE krikbuzz.commentary c SET attempts = c.attempts + 1,
                    available_at = CASE WHEN c.attempts = 0 THEN now() + interval '25 seconds' END
                FROM next n JOIN krikbuzz.deliveries d USING (match_id,seq)
                WHERE c.match_id = n.match_id AND c.seq = n.seq
                RETURNING c.match_id,c.seq,c.line,c.attempts,d.delivered_at > now()-interval '1 minute',d.event
                """, (r, i) -> new Job(r.getString(1), r.getLong(2), r.getString(3), r.getInt(4),
                r.getBoolean(5), r.getString(6)));
        if (jobs.isEmpty()) return;
        var job = jobs.getFirst();
        var line = new Commentary("commentary", job.matchId(), job.seq(), "FALLBACK", job.fallback());
        if (job.fresh() && !provider.unavailable()) {
            try {
                var ball = json.readValue(job.event(), BallEvent.class);
                budget.commentary();
                line = Commentary.generate(ball, provider);
            } catch (AiProvider.Unavailable | AiProvider.Blocked | JsonProcessingException unavailable) {
                // The original factual line is final. Only abandoned leases get a second attempt.
            }
        }
        if (db.update("""
                UPDATE krikbuzz.commentary SET line=?,source=?,available_at=NULL
                WHERE match_id=? AND seq=? AND attempts=?
                """, line.text(), line.source(), job.matchId(), job.seq(), job.attempt()) == 1) {
            events.publishEvent(line);
        }
    }
}
