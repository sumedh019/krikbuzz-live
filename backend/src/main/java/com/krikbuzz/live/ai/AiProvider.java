package com.krikbuzz.live.ai;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

/** Keep trusted system instructions separate from untrusted input. */
public interface AiProvider {
    JsonNode generateJson(String instructions, String input, Map<String, Object> schema);

    class Blocked extends RuntimeException {}
    class Unavailable extends RuntimeException {}
}
