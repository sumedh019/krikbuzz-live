package com.krikbuzz.live.chat;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/matches/{id}/chat")
class ChatController {
    record Submission(JsonNode text) {}

    private final ChatService chat;

    ChatController(ChatService chat) {
        this.chat = chat;
    }

    @PostMapping
    ChatMessage send(@PathVariable String id, @AuthenticationPrincipal Jwt jwt, @RequestBody Submission input) {
        if (input.text() == null || !input.text().isTextual()) throw new ChatException.Invalid();
        return chat.submit(id, UUID.fromString(jwt.getSubject()), input.text().textValue());
    }

    @GetMapping
    ChatService.History read(@PathVariable String id, @RequestParam MultiValueMap<String, String> params) {
        if (!Set.of("after", "before", "limit").containsAll(params.keySet())
                || params.values().stream().anyMatch(values -> values.size() != 1)) throw new ChatException.Invalid();
        Long limit = number(params.getFirst("limit"));
        if (limit != null && limit > 100) throw new ChatException.Invalid();
        return chat.history(id, number(params.getFirst("after")), number(params.getFirst("before")),
                limit == null ? 30 : limit.intValue());
    }

    private Long number(String value) {
        if (value == null) return null;
        if (!value.matches("[0-9]{1,19}")) throw new ChatException.Invalid();
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException overflow) {
            throw new ChatException.Invalid();
        }
    }
}
