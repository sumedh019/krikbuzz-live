package com.krikbuzz.live.match;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The committed delivery log doubles as an ordered outbox. Listeners must be fast and idempotent. */
@Component
class BallDispatcher {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ApplicationEventPublisher publisher;

    BallDispatcher(JdbcTemplate db, ObjectMapper json, ApplicationEventPublisher publisher) {
        this.db = db;
        this.json = json;
        this.publisher = publisher;
    }

    @Transactional
    public void through(String id, long seq) {
        long cursor = db.queryForObject("""
                SELECT published_seq FROM krikbuzz.delivery_dispatch WHERE match_id=? FOR UPDATE
                """, Long.class, id);
        // Another writer may arrive here first. Publish its predecessors before its own event.
        while (cursor < seq) {
            String payload = db.queryForObject("""
                    SELECT event FROM krikbuzz.deliveries WHERE match_id=? AND seq=?
                    """, String.class, id, ++cursor);
            try {
                publisher.publishEvent(json.readValue(payload, BallEvent.class));
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Cannot deserialize committed event", e);
            }
        }
        db.update("UPDATE krikbuzz.delivery_dispatch SET published_seq=? WHERE match_id=?", cursor, id);
    }
}
