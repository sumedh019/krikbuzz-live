package com.krikbuzz.live.ai;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
final class GeminiProvider implements AiProvider {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Set<String> BLOCKS = Set.of("SAFETY", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII");
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final String key;
    private final String model;
    private final int timeout;
    private final URI base;
    private volatile long retryAt;

    @Autowired
    GeminiProvider(@Value("${gemini.api-key}") String key, @Value("${gemini.model}") String model,
                   @Value("${gemini.timeout-ms}") int timeout) {
        this(key, model, timeout, URI.create("https://generativelanguage.googleapis.com/v1beta/models/"));
    }

    GeminiProvider(String key, String model, int timeout, URI base) {
        this.key = key;
        this.model = model;
        this.timeout = timeout;
        this.base = base;
    }

    @Override
    public boolean unavailable() {
        return key.isBlank() || !model.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
                || timeout < 100 || timeout > 15000 || System.currentTimeMillis() < retryAt;
    }

    @Override
    public JsonNode generateJson(String instructions, String input, Map<String, Object> schema) {
        if (unavailable()) throw new Unavailable();
        try {
            var body = Map.of(
                    "systemInstruction", Map.of("parts", List.of(Map.of("text", instructions))),
                    "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", input)))),
                    "generationConfig", Map.of("responseMimeType", "application/json",
                            "responseSchema", schema, "maxOutputTokens", 1024));
            var request = HttpRequest.newBuilder(base.resolve("./" + model + ":generateContent"))
                    .header("x-goog-api-key", key).header("Content-Type", "application/json")
                    .timeout(Duration.ofMillis(timeout))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body))).build();
            var pending = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
            HttpResponse<byte[]> response;
            try {
                // Bound the entire call, including a stalled response body.
                response = pending.get(timeout, TimeUnit.MILLISECONDS);
            } finally {
                if (!pending.isDone()) pending.cancel(true);
            }
            if (response.statusCode() == 429) {
                // One upstream project. Respect a shared cooldown even with per-feature reservations.
                long seconds = response.headers().firstValue("Retry-After")
                        .filter(value -> value.matches("[0-9]{1,9}")).map(Long::parseLong).orElse(60L);
                retryAt = System.currentTimeMillis() + Math.max(1, seconds) * 1000;
            }
            if (response.statusCode() != 200 || response.body().length > 65536) throw new Unavailable();
            return parse(JSON.readTree(response.body()));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Unavailable();
        } catch (IOException | ExecutionException | TimeoutException | IllegalArgumentException failure) {
            // Provider exceptions and bodies can include input or credentials. Never propagate them.
            throw new Unavailable();
        }
    }

    private JsonNode parse(JsonNode response) throws IOException {
        if (response == null || !response.isObject() || response.has("error")) throw new Unavailable();
        var feedback = response.path("promptFeedback");
        checkSafety(feedback);
        if (feedback.has("blockReason")) {
            if (BLOCKS.contains(feedback.path("blockReason").asText())) throw new Blocked();
            throw new Unavailable();
        }
        var candidates = response.path("candidates");
        if (!candidates.isArray() || candidates.size() != 1) throw new Unavailable();
        var candidate = candidates.get(0);
        checkSafety(candidate);
        String reason = candidate.path("finishReason").asText();
        if (BLOCKS.contains(reason)) throw new Blocked();
        var parts = candidate.path("content").path("parts");
        if (!reason.equals("STOP") || !parts.isArray() || parts.size() != 1
                || !parts.get(0).path("text").isTextual() || parts.get(0).path("thought").asBoolean()) {
            throw new Unavailable();
        }
        return JSON.readTree(parts.get(0).get("text").textValue());
    }

    private void checkSafety(JsonNode node) {
        if (!node.has("safetyRatings")) return;
        var ratings = node.get("safetyRatings");
        if (!ratings.isArray()) throw new Unavailable();
        for (JsonNode rating : ratings) {
            if (rating.has("blocked") && !rating.get("blocked").isBoolean()) throw new Unavailable();
            if (rating.path("blocked").asBoolean()) throw new Blocked();
        }
    }

    @PreDestroy
    void close() {
        client.shutdownNow();
    }
}
