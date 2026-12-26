package com.krikbuzz.live.chat;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
class ChatService {
    record History(List<ChatMessage> messages, boolean hasMore) {}

    private final ChatLog log;
    private final ChatModeration moderation;

    ChatService(ChatLog log, ChatModeration moderation) {
        this.log = log;
        this.moderation = moderation;
    }

    @Transactional(propagation = Propagation.NEVER)
    public ChatMessage submit(String matchId, UUID user, String text) {
        if (text == null || text.length() > 500 || text.isBlank()
                || text.codePoints().anyMatch(c -> Character.isISOControl(c)
                || Character.getType(c) == Character.SURROGATE)) throw new ChatException.Invalid();
        log.head(matchId);
        String message = text.strip();
        moderation.check(message);
        return log.append(matchId, user, message);
    }

    History history(String matchId, Long after, Long before, int limit) {
        if ((after != null && before != null) || limit < 1 || limit > 100) throw new ChatException.Invalid();
        log.head(matchId);
        var rows = after != null ? log.after(matchId, after, limit + 1)
                : log.before(matchId, before == null ? Long.MAX_VALUE : before, limit + 1);
        var page = rows.subList(0, Math.min(limit, rows.size()));
        return new History(after == null ? page.reversed() : page, rows.size() > limit);
    }
}
