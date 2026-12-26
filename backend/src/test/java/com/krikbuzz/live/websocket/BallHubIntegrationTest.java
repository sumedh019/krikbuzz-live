package com.krikbuzz.live.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.match.BallEvent;
import com.krikbuzz.live.match.DeliveryLog;
import com.krikbuzz.live.match.MatchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.net.http.WebSocketHandshakeException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@AutoConfigureMockMvc
@Import(BallHubIntegrationTest.Fault.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"simulation.enabled=false", "ADMIN_EMAIL=", "ADMIN_PASSWORD=", "ADMIN_NAME=",
                "websocket.allowed-origins=https://fans.example.org"})
class BallHubIntegrationTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> database = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void key(DynamicPropertyRegistry registry) {
        String key = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
        registry.add("auth.jwt-secret", () -> key);
    }

    static class Fault {
        final AtomicBoolean fail = new AtomicBoolean();

        @EventListener
        @Order(Ordered.HIGHEST_PRECEDENCE)
        void interrupt(BallEvent event) {
            if (fail.getAndSet(false)) throw new IllegalStateException("Test dispatch failure");
        }
    }

    @LocalServerPort int port;
    @Autowired BallHub hub;
    @Autowired MatchService matches;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired ApplicationEventPublisher events;
    @Autowired MockMvc mvc;
    @Autowired Fault fault;
    @MockitoSpyBean DeliveryLog log;

    @BeforeEach
    void resetDemo() {
        await().until(() -> hub.viewerCount("demo") == 0 && hub.viewerCount("second") == 0);
        db.execute("TRUNCATE krikbuzz.teams CASCADE");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V4__seed_demo.sql"))
                .execute(db.getDataSource());
    }

    @Test
    void rejectsInvalidParametersAndOriginsBeforeUpgrade() {
        for (String query : List.of("", "?matchId=demo", "?since=0", "?matchId=demo&since=-1",
                "?matchId=demo&since=1.5", "?matchId=demo&since=1", "?matchId=demo&since=0&since=1",
                "?matchId=demo&since=9223372036854775808", "?matchId=demo&since=0&other=1")) {
            rejected("/ws" + query, null, 400);
        }
        rejected("/ws?matchId=missing&since=0", null, 404);
        rejected("/ws?matchId=demo&since=0", "https://unknown.example.org", 403);
    }

    private void rejected(String path, String origin, int code) {
        assertThatThrownBy(() -> new Viewer(port, path, origin))
                .isInstanceOf(CompletionException.class)
                .cause().isInstanceOfSatisfying(WebSocketHandshakeException.class,
                        failure -> assertThat(failure.getResponse().statusCode()).isEqualTo(code));
    }

    @Test
    void anonymousViewersAreReadOnlyAndCleanedUp() throws Exception {
        try (var viewer = new Viewer(port, "/ws?matchId=demo&since=0", "https://fans.example.org")) {
            viewer.socket.sendText("{\"type\":\"ball\",\"seq\":1}", true).join();
            assertThat(viewer.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
        }
        assertThat(log.latest("demo")).contains(0L);
        await().until(() -> hub.viewerCount("demo") == 0);
    }

    @Test
    void filtersMatchesAndReplaysOnlyMissedEvents() throws Exception {
        db.update("INSERT INTO krikbuzz.matches(id,home,away) VALUES ('second','India','Australia')");
        db.update("INSERT INTO krikbuzz.delivery_dispatch(match_id) VALUES ('second')");
        db.update("""
                INSERT INTO krikbuzz.innings(match_id,cycle_id,number,batting_team,bowling_team)
                VALUES ('second',1,1,'India','Australia')
                """);
        db.update("""
                INSERT INTO krikbuzz.overs(innings_id,number)
                SELECT id,1 FROM krikbuzz.innings WHERE match_id='second'
                """);
        try (var first = new Viewer(port, "demo", 0); var second = new Viewer(port, "second", 0)) {
            matches.advance("second", false);
            matches.advance("demo", false);
            assertThat(second.expect(1).path("matchId").asText()).isEqualTo("second");
            assertThat(first.expect(1).path("matchId").asText()).isEqualTo("demo");
        }
        matches.advance("demo", false);
        matches.advance("demo", false);
        try (var resumed = new Viewer(port, "demo", 1)) {
            resumed.expect(2);
            resumed.expect(3);
            matches.advance("demo", false);
            resumed.expect(4);
        }
    }

    @Test
    void commitsDuringPausedReplayAndDuplicateNotificationsStayOrdered() throws Exception {
        for (int i = 0; i < 3; i++) matches.advance("demo", false);
        var reading = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        doAnswer(call -> {
            reading.countDown();
            if (!resume.await(10, TimeUnit.SECONDS)) throw new IOException("Replay gate timeout");
            return call.callRealMethod();
        }).when(log).page("demo", 0, 3);
        try (var viewer = new Viewer(port, "demo", 0)) {
            assertThat(reading.await(5, TimeUnit.SECONDS)).isTrue();
            var fourth = matches.advance("demo", false);
            events.publishEvent(fourth);
            matches.advance("demo", false);
            resume.countDown();
            for (int seq = 1; seq <= 5; seq++) viewer.expect(seq);
            events.publishEvent(fourth);
            matches.advance("demo", false);
            viewer.expect(6);
        } finally {
            resume.countDown();
        }
    }

    @Test
    void concurrentAdminRequestsReachBothViewersInDatabaseOrder() throws Exception {
        try (var one = new Viewer(port, "demo", 0); var two = new Viewer(port, "demo", 0);
             var pool = Executors.newFixedThreadPool(6)) {
            var tasks = IntStream.range(0, 16).mapToObj(n -> pool.submit(() ->
                    mvc.perform(post("/api/matches/demo/simulate").with(user("admin").roles("ADMIN")))
                            .andExpect(status().isOk()).andReturn())).toList();
            for (var task : tasks) task.get(20, TimeUnit.SECONDS);
            var frames = log.page("demo", 0, 16);
            assertThat(frames).hasSize(16);
            for (var frame : frames) {
                var expected = json.readTree(frame.payload());
                assertThat(one.expect(frame.seq())).isEqualTo(expected);
                assertThat(two.expect(frame.seq())).isEqualTo(expected);
            }
        }
    }

    @Test
    void reconcilesCommitWithoutNotificationAndNeverShowsRollback() throws Exception {
        try (var viewer = new Viewer(port, "demo", 0)) {
            matches.advance("demo", false);
            viewer.expect(1);
            db.execute("ALTER TABLE krikbuzz.deliveries ADD CONSTRAINT abort_second CHECK(seq<>2)");
            try {
                assertThatThrownBy(() -> matches.advance("demo", false))
                        .isInstanceOf(DataIntegrityViolationException.class);
            } finally {
                db.execute("ALTER TABLE krikbuzz.deliveries DROP CONSTRAINT abort_second");
            }
            fault.fail.set(true);
            var committed = matches.advance("demo", false);
            assertThat(Instant.parse(viewer.expect(2).path("timestamp").asText())).isEqualTo(committed.timestamp());
            assertThat(db.queryForObject("SELECT published_seq FROM krikbuzz.delivery_dispatch", Long.class)).isOne();
            matches.advance("demo", false);
            viewer.expect(3);
        }
    }

    @Test
    void blockedAndFailingWriterCannotBlockRealViewerOrSimulation() throws Exception {
        var slow = mock(WebSocketSession.class);
        var attributes = new ConcurrentHashMap<String, Object>();
        attributes.put("subscription", new SocketConfig.Subscription("demo", 0, 0, 0, 0));
        when(slow.getAttributes()).thenReturn(attributes);
        when(slow.isOpen()).thenReturn(true);
        var blocked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            blocked.countDown();
            release.await(10, TimeUnit.SECONDS);
            throw new IOException("Simulated broken transport");
        }).when(slow).sendMessage(any(TextMessage.class));
        hub.afterConnectionEstablished(slow);
        try (var fast = new Viewer(port, "demo", 0)) {
            matches.advance("demo", true);
            assertThat(blocked.await(5, TimeUnit.SECONDS)).isTrue();
            fast.expect(1);
            matches.advance("demo", false);
            fast.expect(2);
            release.countDown();
            await().until(() -> hub.viewerCount("demo") == 1);
            db.update("UPDATE krikbuzz.matches SET next_due_at=now()");
            matches.advance("demo", true);
            fast.expect(3);
        } finally {
            release.countDown();
        }
    }
}
