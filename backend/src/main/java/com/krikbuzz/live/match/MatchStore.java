package com.krikbuzz.live.match;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.ai.Commentary;
import com.krikbuzz.live.match.Cricket.Card;
import com.krikbuzz.live.match.Cricket.Innings;
import com.krikbuzz.live.match.Scoreboard.Batter;
import com.krikbuzz.live.match.Scoreboard.Bowler;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

@Repository
class MatchStore {
    record Match(String id, String home, String away, long cycleId, long lastSeq, Timestamp nextDueAt) {}

    private final JdbcTemplate db;
    private final ObjectMapper json;

    MatchStore(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    List<Match> matches() {
        return db.query("SELECT * FROM krikbuzz.matches ORDER BY id", DataClassRowMapper.newInstance(Match.class));
    }

    Match find(String id) {
        return db.query("SELECT * FROM krikbuzz.matches WHERE id = ?",
                DataClassRowMapper.newInstance(Match.class), id).stream().findFirst()
                .orElseThrow(MatchNotFoundException::new);
    }

    Match lock(String id) {
        return db.query("SELECT * FROM krikbuzz.matches WHERE id = ? FOR UPDATE",
                DataClassRowMapper.newInstance(Match.class), id).stream().findFirst()
                .orElseThrow(MatchNotFoundException::new);
    }

    Instant databaseTime() {
        return db.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();
    }

    Innings current(Match match) {
        return db.queryForObject("""
                SELECT * FROM krikbuzz.innings WHERE match_id = ? AND cycle_id = ?
                ORDER BY number DESC LIMIT 1
                """, DataClassRowMapper.newInstance(Innings.class), match.id(), match.cycleId());
    }

    Innings start(Match match, long cycle, Integer target) {
        boolean first = target == null;
        var innings = db.queryForObject("""
                INSERT INTO krikbuzz.innings (match_id, cycle_id, number, batting_team, bowling_team, target)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING *
                """, DataClassRowMapper.newInstance(Innings.class), match.id(), cycle, first ? 1 : 2,
                first ? match.home() : match.away(), first ? match.away() : match.home(), target);
        db.update("INSERT INTO krikbuzz.overs (innings_id, number) SELECT ?, generate_series(1,20)", innings.id());
        return innings;
    }

    Card card(Innings i) {
        var batting = db.query("""
                SELECT p.id, p.name, coalesce(s.runs,0) AS runs, coalesce(s.balls,0) AS balls,
                       coalesce(s.fours,0) AS fours, coalesce(s.sixes,0) AS sixes,
                       coalesce(s.dismissed,false) AS dismissed
                FROM krikbuzz.players p LEFT JOIN krikbuzz.batting_stats s
                    ON p.id = s.player_id AND s.innings_id = ?
                WHERE p.team = ? ORDER BY p.position
                """, DataClassRowMapper.newInstance(Batter.class), i.id(), i.battingTeam());
        var bowling = db.query("""
                SELECT p.id, p.name, coalesce(s.legal_balls,0) AS legal_balls,
                       coalesce(s.runs,0) AS runs, coalesce(s.wickets,0) AS wickets
                FROM krikbuzz.players p LEFT JOIN krikbuzz.bowling_stats s
                    ON p.id = s.player_id AND s.innings_id = ?
                WHERE p.team = ? AND p.position >= 7 ORDER BY p.position
                """, DataClassRowMapper.newInstance(Bowler.class), i.id(), i.bowlingTeam());
        return new Card(i, batting, bowling);
    }

    void save(BallEvent event, Card after, Innings before, Instant nextDue) {
        var i = after.innings();
        var bat = after.batting().get(before.strikerIndex());
        var bowl = after.bowling().get(before.bowlerIndex());
        db.update("""
                UPDATE krikbuzz.matches SET last_seq = ?, cycle_id = ?, next_due_at = ? WHERE id = ?
                """, event.seq(), event.matchCycleId(), Timestamp.from(nextDue), event.matchId());
        db.update("""
                UPDATE krikbuzz.innings SET runs=?, wickets=?, extras=?, legal_balls=?,
                    striker_index=?, non_striker_index=?, bowler_index=?, free_hit=? WHERE id=?
                """, i.runs(), i.wickets(), i.extras(), i.legalBalls(), i.strikerIndex(),
                i.nonStrikerIndex(), i.bowlerIndex(), i.freeHit(), i.id());
        db.update("""
                UPDATE krikbuzz.overs SET attempts=attempts+1, legal_balls=legal_balls+?, runs=runs+?
                WHERE innings_id=? AND number=?
                """, event.legalDelivery() ? 1 : 0, event.runs() + event.extras(), i.id(), event.over());
        db.update("""
                INSERT INTO krikbuzz.batting_stats (innings_id,player_id,runs,balls,fours,sixes,dismissed)
                VALUES (?,?,?,?,?,?,?) ON CONFLICT (innings_id, player_id) DO UPDATE
                SET runs=excluded.runs, balls=excluded.balls, fours=excluded.fours,
                    sixes=excluded.sixes, dismissed=excluded.dismissed
                """, i.id(), bat.id(), bat.runs(), bat.balls(), bat.fours(), bat.sixes(), bat.dismissed());
        db.update("""
                INSERT INTO krikbuzz.bowling_stats (innings_id,player_id,legal_balls,runs,wickets)
                VALUES (?,?,?,?,?) ON CONFLICT (innings_id, player_id) DO UPDATE
                SET legal_balls=excluded.legal_balls, runs=excluded.runs, wickets=excluded.wickets
                """, i.id(), bowl.id(), bowl.legalBalls(), bowl.runs(), bowl.wickets());
        db.update("""
                INSERT INTO krikbuzz.deliveries
                (match_id,seq,innings_id,over_number,ball,batter_id,bowler_id,outcome,legal_delivery,
                 free_hit,runs,extras,wicket,delivered_at,event)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb)
                """, event.matchId(), event.seq(), i.id(), event.over(), event.ball(), bat.id(), bowl.id(),
                event.outcome().name(), event.legalDelivery(), event.freeHit(), event.runs(), event.extras(),
                event.wicket(), Timestamp.from(event.timestamp()), serialize(event));
        db.update("INSERT INTO krikbuzz.commentary(match_id,seq,line) VALUES (?,?,?)",
                event.matchId(), event.seq(), Commentary.fallback(event));
    }

    private String serialize(BallEvent event) {
        try {
            return json.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize ball event", e);
        }
    }

    void replay(String id, long since, Consumer<String> emit) {
        if (!db.queryForObject("SELECT EXISTS(SELECT 1 FROM krikbuzz.matches WHERE id=?)", Boolean.class, id)) {
            throw new MatchNotFoundException();
        }
        // A positive fetch size in a read-only transaction enables PostgreSQL cursor fetching.
        db.query(connection -> {
            var query = connection.prepareStatement("""
                    SELECT CASE WHEN c.line IS NULL THEN d.event ELSE d.event ||
                        jsonb_build_object('commentary',jsonb_build_object('text',c.line,'source',c.source)) END
                    FROM krikbuzz.deliveries d LEFT JOIN krikbuzz.commentary c USING (match_id,seq)
                    WHERE d.match_id=? AND d.seq>? ORDER BY d.seq
                    """);
            query.setString(1, id);
            query.setLong(2, since);
            query.setFetchSize(128);
            return query;
        }, (RowCallbackHandler) row -> emit.accept(row.getString(1)));
    }
}
