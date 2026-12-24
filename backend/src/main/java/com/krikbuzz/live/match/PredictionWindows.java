package com.krikbuzz.live.match;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/** Resolve natural innings keys even before the first delivery creates the next innings. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class PredictionWindows {
    public record Window(long matchCycleId, int innings, int over) {}

    private final MatchStore store;
    private final JdbcTemplate db;

    PredictionWindows(MatchStore store, JdbcTemplate db) {
        this.store = store;
        this.db = db;
    }

    public List<Window> lockAndRead(String id) {
        return eligible(store.lock(id));
    }

    public List<Window> read(String id) {
        return eligible(store.find(id));
    }

    private List<Window> eligible(MatchStore.Match match) {
        var current = store.current(match);
        var windows = new ArrayList<Window>(2);
        long cycle = match.cycleId();
        if (!current.complete()) {
            Integer next = db.queryForObject("""
                    SELECT min(number) FROM krikbuzz.overs WHERE innings_id=? AND NOT started
                    """, Integer.class, current.id());
            if (next != null) windows.add(new Window(cycle, current.number(), next));
        }
        windows.add(current.number() == 1 ? new Window(cycle, 2, 1) : new Window(Math.incrementExact(cycle), 1, 1));
        return List.copyOf(windows);
    }
}
