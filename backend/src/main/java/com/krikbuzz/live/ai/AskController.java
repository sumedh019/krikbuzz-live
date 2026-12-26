package com.krikbuzz.live.ai;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
class AskController {
    private final AskService service;

    AskController(AskService service) {
        this.service = service;
    }

    record Request(JsonNode question) {}

    @PostMapping("/api/matches/{id}/ask")
    ResponseEntity<Map<String, String>> ask(@PathVariable String id, @AuthenticationPrincipal Jwt jwt,
                                            @RequestBody Request request) {
        String question = request.question() == null ? null : request.question().textValue();
        if (question == null || question.isBlank() || question.length() > 200
                || question.codePoints().anyMatch(Character::isISOControl)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Enter a question of 1–200 characters."));
        }
        return ResponseEntity.ok(Map.of("answer", service.ask(id, UUID.fromString(jwt.getSubject()), question)));
    }

    @ExceptionHandler(AskService.RateLimited.class)
    ResponseEntity<Map<String, String>> limited() {
        return ResponseEntity.status(429).header("Retry-After", "3")
                .body(Map.of("error", "Please wait three seconds between questions."));
    }

    @ExceptionHandler(AiProvider.Unavailable.class)
    ResponseEntity<Map<String, String>> unavailable() {
        return ResponseEntity.status(503).body(Map.of("error", "Ask the Match is temporarily unavailable."));
    }
}
