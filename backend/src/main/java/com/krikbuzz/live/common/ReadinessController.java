package com.krikbuzz.live.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Internal to the production network. Liveness remains independent of the database and Gemini. */
@Profile("production")
@RestController
class ReadinessController {
    private static final Logger log = LoggerFactory.getLogger(ReadinessController.class);
    private final JdbcTemplate db;

    ReadinessController(JdbcTemplate db) {
        this.db = db;
    }

    @GetMapping("/internal/ready")
    ResponseEntity<Map<String, Object>> ready() {
        try {
            var state = db.queryForMap("""
                    SELECT m.last_seq, m.cycle_id, m.last_seq - p.published_seq AS dispatch_lag,
                           floor(extract(epoch FROM clock_timestamp() - d.delivered_at))::bigint AS age_seconds
                    FROM krikbuzz.matches m
                    JOIN krikbuzz.delivery_dispatch p ON p.match_id=m.id
                    JOIN krikbuzz.deliveries d ON d.match_id=m.id AND d.seq=m.last_seq
                    WHERE m.id='demo'
                    """);
            boolean fresh = (long) state.get("age_seconds") < 15;
            if (!fresh) log.atWarn().addKeyValue("last_seq", state.get("last_seq")).log("Demo stalled");
            return ResponseEntity.status(fresh ? 200 : 503).body(state);
        } catch (DataAccessException error) {
            log.warn("Demo not ready ({})", error.getClass().getSimpleName());
            return ResponseEntity.status(503).body(Map.of("status", "unavailable"));
        }
    }
}
