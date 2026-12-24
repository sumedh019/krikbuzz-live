package com.krikbuzz.live.websocket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Real network client shared by handshake, concurrency and server restart tests. */
public final class Viewer implements WebSocket.Listener, AutoCloseable {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();
    private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
    private final StringBuilder fragments = new StringBuilder();
    final CompletableFuture<Integer> closed = new CompletableFuture<>();
    final WebSocket socket;

    public Viewer(int port, String id, long since) {
        this(port, "/ws?matchId=" + id + "&since=" + since, null);
    }

    Viewer(int port, String path, String origin) {
        var builder = HTTP.newWebSocketBuilder().connectTimeout(java.time.Duration.ofSeconds(5));
        if (origin != null) builder.header("Origin", origin);
        socket = builder.buildAsync(URI.create("ws://127.0.0.1:" + port + path), this).join();
    }

    @Override
    public CompletableFuture<?> onText(WebSocket ws, CharSequence text, boolean last) {
        fragments.append(text);
        if (last) {
            messages.add(fragments.toString());
            fragments.setLength(0);
        }
        ws.request(1);
        return null;
    }

    @Override
    public CompletableFuture<?> onClose(WebSocket ws, int code, String reason) {
        closed.complete(code);
        return null;
    }

    public JsonNode next() throws Exception {
        String payload = messages.poll(8, TimeUnit.SECONDS);
        assertThat(payload).as("WebSocket message").isNotNull();
        return JSON.readTree(payload);
    }

    public JsonNode expect(long seq) throws Exception {
        var ball = next();
        assertThat(ball.path("seq").asLong()).isEqualTo(seq);
        assertThat(ball.path("type").asText()).isEqualTo("ball");
        return ball;
    }

    @Override
    public void close() {
        // The JDK acknowledges a peer close after onClose returns. During that callback
        // isOutputClosed() can still be false even though a second close would race the reply.
        if (!closed.isDone() && !socket.isOutputClosed()) socket.sendClose(1000, "").join();
    }
}
