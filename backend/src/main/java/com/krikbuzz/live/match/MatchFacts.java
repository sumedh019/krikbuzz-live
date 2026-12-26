package com.krikbuzz.live.match;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;

@Service
public class MatchFacts {
    public record Snapshot(long cycle, long seq, Scoreboard score, List<Scoreboard.Batter> leaders,
                           List<Scoreboard.Bowler> wicketTakers, int fours, int sixes, Integer previousRuns,
                           String lastResult) {}

    private final MatchStore store;
    private final JdbcTemplate db;

    MatchFacts(MatchStore store, JdbcTemplate db) {
        this.store = store;
        this.db = db;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot current(String id) {
        var match = store.find(id);
        var innings = store.current(match);
        var card = store.card(innings);
        int top = card.batting().stream().mapToInt(Scoreboard.Batter::runs).max().orElse(0);
        var leaders = card.batting().stream().filter(b -> b.runs() == top && b.balls() > 0).toList();
        var takers = card.bowling().stream().filter(b -> b.wickets() > 0)
                .sorted(Comparator.comparingInt(Scoreboard.Bowler::wickets).reversed()).toList();
        Integer previous = db.queryForObject("""
                SELECT max(runs) FROM krikbuzz.overs WHERE innings_id=? AND number=? AND completed
                """, Integer.class, innings.id(), innings.legalBalls() / 6);
        String result = db.query("""
                SELECT event->'scoreboard'->>'result' FROM krikbuzz.deliveries
                WHERE innings_id=(SELECT id FROM krikbuzz.innings WHERE match_id=? AND cycle_id=? AND number=2)
                ORDER BY seq DESC LIMIT 1
                """, (r, n) -> r.getString(1), id, match.cycleId() - 1).stream().findFirst().orElse(null);
        return new Snapshot(match.cycleId(), match.lastSeq(), card.snapshot(), leaders, takers,
                card.batting().stream().mapToInt(Scoreboard.Batter::fours).sum(),
                card.batting().stream().mapToInt(Scoreboard.Batter::sixes).sum(), previous, result);
    }
}
