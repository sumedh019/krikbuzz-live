package com.krikbuzz.live.chat;

public final class ChatException {
    private ChatException() {}

    public static class RateLimited extends RuntimeException {}
    public static class Invalid extends RuntimeException {}
}
