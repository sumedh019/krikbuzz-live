package com.krikbuzz.live.chat;

import com.krikbuzz.live.match.MatchNotFoundException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Repository
public class ChatLog {
    private static final RowMapper<ChatMessage> MESSAGE = (row, index) -> new ChatMessage("chat",
            row.getString("match_id"), row.getLong("id"), row.getString("name"),
            row.getString("body"), row.getTimestamp("sent_at").toInstant());
    private final JdbcTemplate db;

    ChatLog(JdbcTemplate db) {
        this.db = db;
    }

    public long head(String matchId) {
        return db.query("""
                SELECT coalesce(h.last_id,0) FROM krikbuzz.matches m
                LEFT JOIN krikbuzz.chat_heads h ON h.match_id=m.id WHERE m.id=?
                """, (row, i) -> row.getLong(1), matchId).stream().findFirst()
                .orElseThrow(MatchNotFoundException::new);
    }

    @Transactional
    public ChatMessage append(String matchId, UUID user, String text) {
        // Concurrent writers wait for the previous commit. Rollback also releases the ID.
        long id = db.queryForObject("""
                INSERT INTO krikbuzz.chat_heads AS h (match_id,last_id) VALUES (?,1)
                ON CONFLICT (match_id) DO UPDATE SET last_id=h.last_id+1 RETURNING last_id
                """, Long.class, matchId);
        return db.queryForObject("""
                INSERT INTO krikbuzz.chat_messages (match_id,id,user_id,name,body)
                SELECT ?,?,id,name,? FROM krikbuzz.users WHERE id=?
                RETURNING match_id,id,name,body,sent_at
                """, MESSAGE, matchId, id, text, user);
    }

    public List<ChatMessage> after(String matchId, long cursor, int limit) {
        return db.query("""
                SELECT match_id,id,name,body,sent_at FROM krikbuzz.chat_messages
                WHERE match_id=? AND id>? ORDER BY id LIMIT ?
                """, MESSAGE, matchId, cursor, limit);
    }

    List<ChatMessage> before(String matchId, long cursor, int limit) {
        return db.query("""
                SELECT match_id,id,name,body,sent_at FROM krikbuzz.chat_messages
                WHERE match_id=? AND id<? ORDER BY id DESC LIMIT ?
                """, MESSAGE, matchId, cursor, limit);
    }
}
