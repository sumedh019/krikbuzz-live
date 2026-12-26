package com.krikbuzz.live.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.ai.AiProvider;
import com.krikbuzz.live.match.MatchService;
import com.krikbuzz.live.websocket.Viewer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"simulation.enabled=false", "ADMIN_EMAIL=", "ADMIN_NAME=", "ADMIN_PASSWORD="})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class ChatIntegrationTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> database = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void key(DynamicPropertyRegistry registry) {
        String secret = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
        registry.add("auth.jwt-secret", () -> secret);
    }

    private static final String PATH = "/api/matches/demo/chat";
    @LocalServerPort int port;
    @Autowired MockMvc mvc;
    @Autowired ChatLog log;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired TransactionTemplate tx;
    @Autowired MatchService matches;
    @MockitoBean AiProvider ai;
    private final UUID user = UUID.randomUUID();

    @BeforeEach
    void setup() {
        db.execute("TRUNCATE krikbuzz.teams, krikbuzz.users CASCADE");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V4__seed_demo.sql"))
                .execute(db.getDataSource());
        db.update("INSERT INTO krikbuzz.users(id,email,name,password_hash,role) VALUES (?,?,'Fan','!','FAN')",
                user, user + "@example.com");
        when(ai.generateJson(anyString(), anyString(), anyMap())).thenReturn(decision("ALLOW"));
    }

    private JsonNode decision(String value) {
        return json.createObjectNode().put("decision", value);
    }

    private ResultActions send(String text) throws Exception {
        return mvc.perform(post(PATH).with(jwt().jwt(j -> j.subject(user.toString()))).contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("text", text, "name", "Imposter", "id", 999))));
    }

    @Test
    void realBearerIdentityAndPublicHistoryWithNoPrivateFields() throws Exception {
        mvc.perform(post(PATH)).andExpect(status().isUnauthorized());
        var signup = mvc.perform(post("/api/auth/signup").contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("name", "Cricket Fan", "email", "fan@example.org",
                        "password", UUID.randomUUID().toString())))).andExpect(status().isOk()).andReturn();
        String token = json.readTree(signup.getResponse().getContentAsByteArray()).get("token").asText();
        mvc.perform(post(PATH).header("Authorization", "Bearer " + token).contentType(APPLICATION_JSON)
                .content("""
                        {"text":"  What a catch!  ","name":"Fake","userId":"bad"}
                        """)).andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Cricket Fan"))
                .andExpect(jsonPath("$.text").value("What a catch!")).andExpect(jsonPath("$.id").value(1));
        var response = mvc.perform(get(PATH)).andExpect(status().isOk()).andReturn().getResponse();
        var entry = json.readTree(response.getContentAsByteArray()).at("/messages/0");
        assertThat(entry.fieldNames()).toIterable().containsExactlyInAnyOrder("id","matchId","type","text","name","timestamp");
        assertThat(entry.get("text").asText()).isEqualTo("What a catch!");
        assertThat(log.head("demo")).isOne();
    }

    @Test
    void validatesTextHistoryAndUnknownMatchesBeforeCallingProvider() throws Exception {
        for (String invalid : List.of(" ", "x".repeat(501), "a\u0000b")) send(invalid).andExpect(status().isBadRequest());
        mvc.perform(get("/api/matches/absent/chat")).andExpect(status().isNotFound());
        mvc.perform(post("/api/matches/absent/chat").with(jwt().jwt(j -> j.subject(user.toString())))
                .contentType(APPLICATION_JSON).content("{\"text\":\"Hello\"}")).andExpect(status().isNotFound());
        for (String q : List.of("limit=0", "limit=101", "after=-1", "before=x", "before=1&after=2", "limit=1&limit=3")) {
            mvc.perform(get(PATH + "?" + q)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(ai);
        assertThat(db.queryForObject("SELECT count(*) FROM krikbuzz.chat_attempts", Long.class)).isEqualTo(4);
    }

    @Test
    void blockedMalformedAndUnavailableAttemptsConsumeQuotaWithoutPublication() throws Exception {
        when(ai.generateJson(anyString(), anyString(), anyMap()))
                .thenReturn(decision("BLOCK"), decision("maybe"), json.createObjectNode().put("decision", "ALLOW").put("extra", true))
                .thenThrow(new AiProvider.Unavailable());
        try (var viewer = new Viewer(port, "demo", 0)) {
            send("abusive").andExpect(status().isUnprocessableEntity());
            send("bad response").andExpect(status().isServiceUnavailable());
            send("ambiguous").andExpect(status().isServiceUnavailable());
            send("provider timeout").andExpect(status().isServiceUnavailable());
            assertThat(log.head("demo")).isZero();
            doReturn(decision("ALLOW")).when(ai).generateJson(anyString(), anyString(), anyMap());
            send("approved").andExpect(status().isOk());
            send("too many").andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
            var message = viewer.next();
            assertThat(message.get("text").asText()).isEqualTo("approved");
            assertThat(message.has("seq")).isFalse();
            assertThat(db.queryForObject("SELECT count(*) FROM krikbuzz.chat_messages", Long.class)).isOne();
        }
    }

    @Test
    void simultaneousAttemptsAcrossMatchesHaveExactlyFiveSlotsAndExpireIndividually() throws Exception {
        db.update("INSERT INTO krikbuzz.matches(id,home,away) VALUES ('second','India','Australia')");
        var start = new CyclicBarrier(10);
        try (var pool = Executors.newFixedThreadPool(10)) {
            var tasks = new ArrayList<java.util.concurrent.Future<Integer>>();
            for (int i = 0; i < 10; i++) {
                String path = i % 2 == 0 ? PATH : "/api/matches/second/chat";
                tasks.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return mvc.perform(post(path).with(jwt().jwt(j -> j.subject(user.toString())))
                            .contentType(APPLICATION_JSON).content("{\"text\":\"hello\"}"))
                            .andReturn().getResponse().getStatus();
                }));
            }
            var results = new ArrayList<Integer>();
            for (var task : tasks) results.add(task.get(15, TimeUnit.SECONDS));
            assertThat(results).containsExactlyInAnyOrder(200,200,200,200,200,429,429,429,429,429);
        }
        verify(ai, times(5)).generateJson(anyString(), anyString(), anyMap());
        db.update("""
                UPDATE krikbuzz.chat_attempts SET attempted_at=clock_timestamp()-interval '11 seconds'
                WHERE ctid=(SELECT ctid FROM krikbuzz.chat_attempts LIMIT 1)
                """);
        send("new slot").andExpect(status().isOk());
        send("no more slots").andExpect(status().isTooManyRequests());
    }

    @Test
    void rollbackReconnectAndPaginationUseIndependentIds() throws Exception {
        try (var viewer = new Viewer(port, "demo", 0)) {
            tx.executeWithoutResult(status -> {
                log.append("demo", user, "rolled back");
                status.setRollbackOnly();
            });
            send("one").andExpect(status().isOk());
            var message = viewer.next();
            assertThat(message.get("text").asText()).isEqualTo("one");
            assertThat(message.get("id").asLong()).isOne();
            matches.advance("demo", false);
            viewer.expect(1);
        }
        log.append("demo", user, "two");
        log.append("demo", user, "three");
        try (var resumed = new Viewer(port, "demo", 1)) {
            log.append("demo", user, "four");
            assertThat(resumed.next().get("id").asLong()).isEqualTo(4);
            mvc.perform(get(PATH + "?after=1&limit=2")).andExpect(jsonPath("$.hasMore").value(true))
                    .andExpect(jsonPath("$.messages[0].id").value(2)).andExpect(jsonPath("$.messages[1].id").value(3));
            mvc.perform(get(PATH + "?before=3&limit=2")).andExpect(jsonPath("$.hasMore").value(false))
                    .andExpect(jsonPath("$.messages[0].id").value(1)).andExpect(jsonPath("$.messages[1].id").value(2));
            mvc.perform(get(PATH + "?limit=2")).andExpect(jsonPath("$.messages[0].id").value(3))
                    .andExpect(jsonPath("$.messages[1].id").value(4));
        }
    }

    @Test
    void slowModerationHoldsNoTransactionAndDoesNotDelayBallDelivery() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(ai.generateJson(anyString(), anyString(), anyMap())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            entered.countDown();
            if (!release.await(15, TimeUnit.SECONDS)) throw new AssertionError("Gate timed out");
            return decision("ALLOW");
        });
        try (var viewer = new Viewer(port, "demo", 0); var pool = Executors.newSingleThreadExecutor()) {
            var request = pool.submit(() -> send("Great game"));
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                matches.advance("demo", false);
                viewer.expect(1);
                assertThat(log.head("demo")).isZero();
            } finally {
                release.countDown();
            }
            request.get().andExpect(status().isOk());
            assertThat(viewer.next().path("type").asText()).isEqualTo("chat");
        }
    }
}
