package com.krikbuzz.live.ai;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

/** Keep trusted system instructions separate from untrusted input. */
public interface AiProvider {
    JsonNode generateJson(String instructions, String input, Map<String, Object> schema);

    /** Check availability before reserving shared database budget. */
    default boolean unavailable() { return false; }

    class Blocked extends RuntimeException {}
    class Unavailable extends RuntimeException {}
}
