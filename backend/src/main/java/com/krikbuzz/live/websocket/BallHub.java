package com.krikbuzz.live.websocket;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.ai.Commentary;
import com.krikbuzz.live.chat.ChatLog;
import com.krikbuzz.live.match.BallEvent;
import com.krikbuzz.live.match.DeliveryLog;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.standard.StandardWebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@Component
class BallHub extends AbstractWebSocketHandler {
    private static final Logger logger = LoggerFactory.getLogger(BallHub.class);
    private static final int MAX_CONNECTIONS = 128;
    private final DeliveryLog log;
    private final ChatLog chat;
    private final ObjectMapper json;
    private final java.util.concurrent.ScheduledExecutorService chatReader =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("ws-chat").factory());
    private final ConcurrentHashMap<String, Room> rooms = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor writers = new ThreadPoolExecutor(0, MAX_CONNECTIONS, 30, TimeUnit.SECONDS,
            new SynchronousQueue<>(), Thread.ofPlatform().daemon().name("ws-writer-", 0).factory());
    private final java.util.concurrent.ScheduledExecutorService fanout =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("ws-fanout").factory());

    private static final class Room {
        final CopyOnWriteArraySet<Subscriber> clients = new CopyOnWriteArraySet<>();
        final AtomicLong target = new AtomicLong();
        // The single fan-out worker owns both fields after registration.
        long sent;
        long checkedAt;
        long failedAt;

        Room(long initial) {
            sent = initial;
        }
    }

    BallHub(DeliveryLog log, ChatLog chat, ObjectMapper json) {
        this.chat = chat;
        this.json = json;
        this.log = log;
    }

    @PostConstruct
    void start() {
        chatReader.scheduleWithFixedDelay(() -> rooms.forEach(this::pumpChat), 0, 150, TimeUnit.MILLISECONDS);
        fanout.scheduleWithFixedDelay(() -> rooms.forEach(this::pump), 0, 15, TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    void shutdown() {
        chatReader.shutdownNow();
        fanout.shutdownNow();
        rooms.values().forEach(room -> room.clients.forEach(client -> client.stop(CloseStatus.GOING_AWAY)));
        writers.shutdownNow();
    }

    @EventListener
    void onCommentary(Commentary line) throws JsonProcessingException {
        Room room = rooms.get(line.matchId());
        if (room == null) return;
        var frame = new DeliveryLog.Frame(line.seq(), json.writeValueAsString(line));
        for (Subscriber client : room.clients) client.offerCommentary(frame);
    }

    @EventListener
    void onBall(BallEvent ball) {
        // Called inside BallDispatcher. Never touch the database, sockets or per-client queues here.
        Room room = rooms.get(ball.matchId());
        if (room != null) room.target.accumulateAndGet(ball.seq(), Math::max);
    }

    // PostgreSQL exposes only committed messages. A failed read leaves every viewer's cursor intact.
    private void pumpChat(String id, Room room) {
        var clients = room.clients.toArray(Subscriber[]::new);
        if (clients.length == 0) return;
        long after = Long.MAX_VALUE;
        for (Subscriber client : clients) after = Math.min(after, client.queuedChat());
        try {
            for (var message : chat.after(id, after, 32)) {
                String payload = json.writeValueAsString(message);
                for (Subscriber client : clients) client.offerChat(message.id(), payload);
            }
        } catch (JsonProcessingException | RuntimeException failure) {
            logger.warn("Chat delivery will retry for match {} ({})", id, failure.getClass().getSimpleName());
        }
    }

    private void pump(String id, Room room) {
        try {
            long now = System.nanoTime();
            if (room.failedAt != 0 && now - room.failedAt < TimeUnit.SECONDS.toNanos(1)) return;
            if (room.checkedAt == 0 || now - room.checkedAt >= TimeUnit.MILLISECONDS.toNanos(300)) {
                room.checkedAt = now;
                // Recover a lost notification even if no subsequent delivery arrives.
                var head = log.head(id).orElseThrow();
                room.target.accumulateAndGet(head.seq(), Math::max);
                // A durable invalidation survives lost dispatch events and costs no aggregate query.
                for (Subscriber client : room.clients) client.leaderboard(head.leaderboardVersion());
            }
            long target = room.target.get();
            if (room.sent >= target) return;
            for (var frame : log.page(id, room.sent, target)) {
                if (frame.seq() != room.sent + 1) throw new IllegalStateException("Delivery gap");
                for (Subscriber client : room.clients) client.offer(frame);
                room.sent = frame.seq();
            }
        } catch (RuntimeException failure) {
            room.failedAt = System.nanoTime();
            logger.warn("WebSocket dispatch will retry for match {} ({})", id, failure.getClass().getSimpleName());
        }
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        var subscription = (SocketConfig.Subscription) session.getAttributes().get("subscription");
        if (session instanceof StandardWebSocketSession standard) {
            standard.getNativeSession().getUserProperties().put("org.apache.tomcat.websocket.BLOCKING_SEND_TIMEOUT", 3000L);
        }
        session.setTextMessageSizeLimit(256);
        session.setBinaryMessageSizeLimit(256);
        var client = new Subscriber(session, log, subscription);
        session.getAttributes().put("client", client);
        String id = subscription.matchId();
        rooms.compute(id, (key, existing) -> {
            Room room = existing == null ? new Room(subscription.atHandshake()) : existing;
            room.clients.add(client);
            return room;
        });
        try {
            writers.execute(() -> serve(id, client));
        } catch (RejectedExecutionException full) {
            remove(id, client);
            session.close(Subscriber.OVERLOADED);
        }
    }

    private void serve(String id, Subscriber client) {
        try {
            client.run();
        } catch (InterruptedException shutdown) {
            Thread.currentThread().interrupt();
            client.stop(CloseStatus.GOING_AWAY);
        } catch (IOException | RuntimeException failure) {
            logger.debug("Closing viewer for match {} ({})", id, failure.getClass().getSimpleName());
            client.stop(CloseStatus.SERVER_ERROR);
        } finally {
            remove(id, client);
            try {
                client.close();
            } catch (IOException | RuntimeException closed) {
                logger.debug("Viewer already disconnected for match {}", id);
            }
        }
    }

    private void remove(String id, Subscriber client) {
        rooms.computeIfPresent(id, (key, room) -> {
            room.clients.remove(client);
            return room.clients.isEmpty() ? null : room;
        });
    }

    int viewerCount(String id) {
        Room room = rooms.get(id);
        return room == null ? 0 : room.clients.size();
    }

    @Override
    public void handleMessage(WebSocketSession session, WebSocketMessage<?> message) {
        var client = (Subscriber) session.getAttributes().get("client");
        if (message instanceof PongMessage) client.pong();
        else client.stop(CloseStatus.POLICY_VIOLATION);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable error) {
        var client = (Subscriber) session.getAttributes().get("client");
        if (client != null) client.stop(CloseStatus.SERVER_ERROR);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        var client = (Subscriber) session.getAttributes().get("client");
        if (client != null) client.stop(status);
    }
}
