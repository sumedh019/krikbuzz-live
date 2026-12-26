package com.krikbuzz.live.match;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Freeze the public match head before interpretation. Read only immutable deliveries up to that head. */
@Service
public class MatchFacts {
    public record Player(String name, String team) {}
    public record Head(String id, long cycle, long seq, Scoreboard score, List<Player> players) {}
    public record Game(long cycle, List<BallEvent> balls) {}

    private final MatchStore store;
    private final JdbcTemplate db;
    private final ObjectMapper json;

    MatchFacts(MatchStore store, JdbcTemplate db, ObjectMapper json) {
        this.store = store;
        this.db = db;
        this.json = json;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Head capture(String id) {
        var match = store.find(id);
        var players = db.query("SELECT name,team FROM krikbuzz.players WHERE team IN (?,?) ORDER BY id",
                (r, n) -> new Player(r.getString(1), r.getString(2)), match.home(), match.away());
        return new Head(id, match.cycleId(), match.lastSeq(), store.card(store.current(match)).snapshot(),
                List.copyOf(players));
    }

    public Game read(Head head, long cycle) {
        if (cycle < 1 || cycle > head.cycle()) return new Game(cycle, List.of());
        var balls = db.query("""
                SELECT d.event FROM krikbuzz.innings i
                JOIN krikbuzz.deliveries d ON d.innings_id=i.id AND d.match_id=i.match_id
                WHERE i.match_id=? AND i.cycle_id=? AND d.seq<=?
                ORDER BY d.seq
                """, (r, n) -> {
            try {
                return json.readValue(r.getString(1), BallEvent.class);
            } catch (JsonProcessingException invalid) {
                throw new IllegalStateException("Invalid stored delivery", invalid);
            }
        }, head.id(), cycle, head.seq());
        return new Game(cycle, List.copyOf(balls));
    }
}
