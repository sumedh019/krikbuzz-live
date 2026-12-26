package com.krikbuzz.live.websocket;

import com.krikbuzz.live.match.DeliveryLog;
import com.krikbuzz.live.match.DeliveryLog.Frame;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Only the assigned writer thread calls sendMessage or advances cursor. */
final class Subscriber {
    static final CloseStatus OVERLOADED = new CloseStatus(1013, "Reconnect from last sequence");
    private static final long PING_INTERVAL = Duration.ofSeconds(15).toNanos();
    private final ArrayBlockingQueue<Frame> pending = new ArrayBlockingQueue<>(128);
    private final ArrayBlockingQueue<Frame> commentary = new ArrayBlockingQueue<>(64);
    private final ArrayBlockingQueue<String> chat = new ArrayBlockingQueue<>(64);
    // Only the independent chat reader advances this cursor after registration.
    private long queuedChat;
    private final AtomicReference<CloseStatus> closing = new AtomicReference<>();
    private final WebSocketSession socket;
    private final DeliveryLog log;
    private final String matchId;
    private volatile long lastPong = System.nanoTime();
    private volatile long cursor;
    // Latest-only invalidations never consume ball queue capacity or change the replay cursor.
    private volatile long leaderboardVersion;
    private long notifiedVersion;
    private long lastPing = lastPong;

    Subscriber(WebSocketSession socket, DeliveryLog log, SocketConfig.Subscription subscription) {
        this.socket = socket;
        this.log = log;
        this.matchId = subscription.matchId();
        this.cursor = subscription.since();
        this.queuedChat = subscription.chatId();
        this.notifiedVersion = subscription.leaderboardVersion();
    }

    void offer(Frame frame) {
        if (frame.seq() > cursor && closing.get() == null && !pending.offer(frame)) {
            stop(OVERLOADED);
        }
    }

    void offerCommentary(Frame frame) {
        if (closing.get() == null && !commentary.offer(frame)) stop(OVERLOADED);
    }

    long queuedChat() {
        return queuedChat;
    }

    void offerChat(long id, String payload) {
        if (id <= queuedChat || closing.get() != null) return;
        if (id != queuedChat + 1 || !chat.offer(payload)) {
            stop(OVERLOADED);
            return;
        }
        queuedChat = id;
    }

    void leaderboard(long version) {
        leaderboardVersion = version;
    }

    void pong() {
        lastPong = System.nanoTime();
    }

    void stop(CloseStatus reason) {
        closing.compareAndSet(null, reason);
    }

    void run() throws IOException, InterruptedException {
        // Already registered. Live arrivals during this read and the entire replay go into pending.
        replayThrough(log.latest(matchId).orElseThrow());
        for (Frame line : log.recentCommentary(matchId, cursor)) {
            if (active()) write(line.payload());
        }
        while (active()) {
            var frame = pending.poll(chat.isEmpty() ? 150 : 0, TimeUnit.MILLISECONDS);
            if (frame != null && frame.seq() > cursor) {
                if (frame.seq() > cursor + 1) replayThrough(frame.seq() - 1);
                if (active()) send(frame);
            }
            // One chat message per turn so a backlog never takes priority over the next ball.
            var message = chat.poll();
            if (active() && message != null) write(message);
            // A fast model can finish before the ball reaches fan-out. Never move cursor here.
            var line = commentary.peek();
            if (active() && line != null && line.seq() <= cursor) write(commentary.remove().payload());
            long version = leaderboardVersion;
            if (active() && version > notifiedVersion) {
                // The handshake restricts matchId to ASCII letters, digits, underscores and hyphens.
                socket.sendMessage(new TextMessage("""
                        {"type":"leaderboard","matchId":"%s","version":%d}
                        """.formatted(matchId, version)));
                notifiedVersion = version;
            }
            heartbeat();
        }
    }

    private void replayThrough(long highWater) throws IOException {
        while (active() && cursor < highWater) {
            var page = log.page(matchId, cursor, highWater);
            if (page.isEmpty()) throw new IOException("Missing committed range");
            for (Frame frame : page) {
                if (!active()) return;
                send(frame);
                heartbeat();
            }
        }
    }

    private void send(Frame frame) throws IOException {
        if (frame.seq() != cursor + 1) throw new IOException("Non-contiguous delivery log");
        write(frame.payload());
        cursor = frame.seq();
    }

    private void write(String payload) throws IOException {
        long start = System.nanoTime();
        socket.sendMessage(new TextMessage(payload));
        if (System.nanoTime() - start > TimeUnit.SECONDS.toNanos(3)) stop(OVERLOADED);
    }

    private boolean active() {
        return closing.get() == null && socket.isOpen();
    }

    private void heartbeat() throws IOException {
        long now = System.nanoTime();
        if (now - lastPong > 3 * PING_INTERVAL) stop(CloseStatus.SESSION_NOT_RELIABLE);
        if (active() && now - lastPing >= PING_INTERVAL) {
            lastPing = now;
            socket.sendMessage(new PingMessage());
        }
    }

    void close() throws IOException {
        var reason = closing.get();
        if (socket.isOpen()) socket.close(reason == null ? CloseStatus.NORMAL : reason);
    }
}
