package com.krikbuzz.live.ai;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AiBudget {
    private final JdbcTemplate db;
    private final Limit commentary;
    private final Limit ask;
    private final Limit chat;
    private record Limit(String feature, int rpm, int daily) {}

    AiBudget(JdbcTemplate db,
             @Value("${gemini.commentary-rpm}") int commentaryRpm,
             @Value("${gemini.commentary-daily}") int commentaryDaily,
             @Value("${gemini.ask-rpm}") int askRpm,
             @Value("${gemini.ask-daily}") int askDaily,
             @Value("${gemini.chat-rpm}") int chatRpm,
             @Value("${gemini.chat-daily}") int chatDaily) {
        this.db = db;
        commentary = new Limit("commentary", commentaryRpm, commentaryDaily);
        ask = new Limit("ask", askRpm, askDaily);
        chat = new Limit("chat", chatRpm, chatDaily);
    }

    public void chat() { reserve(chat); }
    void commentary() { reserve(commentary); }
    void ask() { reserve(ask); }

    // Atomic per-feature reservation. Only successful reservations count, including failed calls.
    private void reserve(Limit limit) {
        if (limit.rpm() <= 0 || limit.daily() <= 0 || db.update("""
                INSERT INTO krikbuzz.ai_usage AS u VALUES
                  (?, date_trunc('minute', now()), 1, date_trunc('day', now(), 'UTC'), 1)
                ON CONFLICT (feature) DO UPDATE SET
                  minute_start = excluded.minute_start, day_start = excluded.day_start,
                  minute_count = CASE WHEN u.minute_start < excluded.minute_start THEN 1 ELSE u.minute_count+1 END,
                  day_count = CASE WHEN u.day_start < excluded.day_start THEN 1 ELSE u.day_count+1 END
                WHERE (u.minute_start < excluded.minute_start OR u.minute_count < ?)
                  AND (u.day_start < excluded.day_start OR u.day_count < ?)
                  AND u.minute_start <= excluded.minute_start
                """, limit.feature(), limit.rpm(), limit.daily()) == 0) {
            throw new AiProvider.Unavailable();
        }
    }
}
