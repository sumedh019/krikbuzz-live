package com.krikbuzz.live.chat;

import java.time.Instant;

/** Public representation shared by HTTP and the native WebSocket. */
public record ChatMessage(String type, String matchId, long id, String name, String text, Instant timestamp) {}
