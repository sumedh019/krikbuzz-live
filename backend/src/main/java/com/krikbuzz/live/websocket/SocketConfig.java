package com.krikbuzz.live.websocket;

import com.krikbuzz.live.chat.ChatLog;
import com.krikbuzz.live.match.DeliveryLog;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;

@Configuration
@EnableWebSocket
class SocketConfig implements WebSocketConfigurer, HandshakeInterceptor {
    record Subscription(String matchId, long since, long atHandshake, long leaderboardVersion, long chatId) {}

    private final BallHub hub;
    private final DeliveryLog log;
    private final String[] origins;
    private final ChatLog chat;

    SocketConfig(BallHub hub, DeliveryLog log, ChatLog chat,
                 @Value("${websocket.allowed-origins}") String configured) {
        this.hub = hub;
        this.log = log;
        this.chat = chat;
        this.origins = Arrays.stream(configured.split(",")).map(String::trim)
                .filter(s -> !s.isEmpty()).toArray(String[]::new);
        for (String origin : origins) {
            if (origin.contains("*") || !origin.matches("https?://[^/?#@\\s]+")) {
                throw new IllegalArgumentException("Use exact HTTP(S) origins in WS_ALLOWED_ORIGINS");
            }
        }
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(hub, "/ws").addInterceptors(this).setAllowedOrigins(origins);
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Map<String, Object> attributes) {
        var params = ((ServletServerHttpRequest) request).getServletRequest().getParameterMap();
        if (!params.keySet().equals(Set.of("matchId", "since"))
                || params.get("matchId").length != 1 || params.get("since").length != 1) {
            return reject(response, HttpStatus.BAD_REQUEST);
        }
        String id = params.get("matchId")[0];
        String cursor = params.get("since")[0];
        if (!id.matches("[a-zA-Z0-9_-]{1,64}") || !cursor.matches("[0-9]{1,19}")) {
            return reject(response, HttpStatus.BAD_REQUEST);
        }
        long since;
        try {
            since = Long.parseLong(cursor);
        } catch (NumberFormatException overflow) {
            return reject(response, HttpStatus.BAD_REQUEST);
        }
        var latest = log.head(id);
        if (latest.isEmpty()) return reject(response, HttpStatus.NOT_FOUND);
        if (since > latest.get().seq()) return reject(response, HttpStatus.BAD_REQUEST);
        attributes.put("subscription", new Subscription(id, since, latest.get().seq(),
                latest.get().leaderboardVersion(), chat.head(id)));
        return true;
    }

    private boolean reject(ServerHttpResponse response, HttpStatus status) {
        response.setStatusCode(status);
        return false;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler handler, Exception failure) {}
}
