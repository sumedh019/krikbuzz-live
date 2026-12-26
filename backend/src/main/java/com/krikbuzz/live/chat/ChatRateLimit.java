package com.krikbuzz.live.chat;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.UUID;

@Service
class ChatRateLimit {
    private final JdbcTemplate db;

    ChatRateLimit(JdbcTemplate db) {
        this.db = db;
    }

    /** Charge the verified account before reading the body. Moderation cannot roll this back. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int reserve(UUID user) {
        db.queryForObject("SELECT id FROM krikbuzz.users WHERE id=? FOR NO KEY UPDATE", UUID.class, user);
        Timestamp now = db.queryForObject("SELECT clock_timestamp()", Timestamp.class);
        db.update("DELETE FROM krikbuzz.chat_attempts WHERE user_id=? AND attempted_at<=?",
                user, Timestamp.from(now.toInstant().minusSeconds(10)));
        var attempts = db.queryForList("""
                SELECT attempted_at FROM krikbuzz.chat_attempts WHERE user_id=? ORDER BY attempted_at
                """, Timestamp.class, user);
        if (attempts.size() >= 5) {
            var expiry = attempts.getFirst().toInstant().plusSeconds(10);
            return (int) Math.ceil(java.time.Duration.between(now.toInstant(), expiry).toNanos() / 1e9);
        }
        db.update("INSERT INTO krikbuzz.chat_attempts(user_id,attempted_at) VALUES (?,?)", user, now);
        return 0;
    }
}
