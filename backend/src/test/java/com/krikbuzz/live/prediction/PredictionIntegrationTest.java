package com.krikbuzz.live.prediction;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.match.BallEvent;
import com.krikbuzz.live.match.MatchService;
import com.krikbuzz.live.match.Outcome;
import com.krikbuzz.live.match.OutcomeSource;
import com.krikbuzz.live.prediction.PredictionService.Pick;
import com.krikbuzz.live.websocket.Viewer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static com.krikbuzz.live.match.Outcome.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"simulation.enabled=false", "ADMIN_EMAIL=", "ADMIN_NAME=", "ADMIN_PASSWORD="})
@AutoConfigureMockMvc
class PredictionIntegrationTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> database = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void key(DynamicPropertyRegistry registry) {
        String secret = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
        registry.add("auth.jwt-secret", () -> secret);
    }

    private static final String PATH = "/api/matches/demo/predictions";
    private static final String BOARD = "/api/matches/demo/leaderboard";
    private static final String BODY = """
            {"innings":1,"over":1,"bucket":"6-10","points":500,"userId":"fake","role":"ADMIN"}
            """;
    private static final List<String> BUCKETS = List.of("0-5", "6-10", "11+");
    @Autowired PredictionService picks;
    @Autowired PredictionSettlement settlement;
    @Autowired TransactionTemplate tx;
    @Autowired MatchService matches;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @LocalServerPort int port;
    @MockitoBean OutcomeSource outcomes;

    private UUID fan(int n) {
        return new UUID(0, n);
    }

    @BeforeEach
    void reset() {
        db.execute("TRUNCATE krikbuzz.teams, krikbuzz.users CASCADE");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V4__seed_demo.sql"))
                .execute(db.getDataSource());
        for (int n = 1; n <= 3; n++) {
            db.update("""
                    INSERT INTO krikbuzz.users(id,name,email,role,password_hash) VALUES (?,?,?,'FAN','!')
                    """, fan(n), "Player " + n, n + "@example.com");
        }
    }

    private BallEvent play(Outcome outcome) {
        when(outcomes.next(anyBoolean())).thenReturn(outcome);
        return matches.advance("demo", false);
    }

    private PredictionService.Prediction pick(int fan, int innings, int over, String bucket) {
        return picks.submit("demo", fan(fan), new Pick(innings, over, bucket, null));
    }

    @Test
    void validatesInputAndOnlyShowsOwnPredictions() throws Exception {
        var auth = jwt().jwt(j -> j.subject(fan(1).toString()));
        mvc.perform(get(BOARD)).andExpect(status().isOk()).andExpect(jsonPath("$.entries").isEmpty());
        mvc.perform(get("/api/matches/unknown/leaderboard")).andExpect(status().isNotFound());
        mvc.perform(post("/api/matches/unknown/predictions").with(auth).contentType(APPLICATION_JSON)
                .content(BODY)).andExpect(status().isNotFound());
        mvc.perform(post(PATH).contentType(APPLICATION_JSON).content(BODY)).andExpect(status().isUnauthorized());
        for (String invalid : List.of("{}", BODY.replace("6-10", "10+"), BODY.replace(":1,", ":0,"),
                BODY.replace("innings\":1", "innings\":3"), BODY.replace("over\":1", "over\":21"),
                BODY.replace("over\":1", "over\":1.7"), BODY.replace("points\":500", "matchCycleId\":-1"))) {
            mvc.perform(post(PATH).with(auth).contentType(APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").exists());
        }
        mvc.perform(post(PATH).with(auth).contentType(APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.matchCycleId").value(1)).andExpect(jsonPath("$.points").value(0))
                .andExpect(jsonPath("$.userId").doesNotExist());
        mvc.perform(post(PATH).with(auth).contentType(APPLICATION_JSON).content(BODY.replace("6-10", "11+")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").exists());
        mvc.perform(get(PATH).with(auth)).andExpect(jsonPath("$.predictions[0].bucket").value("6-10"));
        mvc.perform(get(PATH)).andExpect(jsonPath("$.predictions").isEmpty())
                .andExpect(jsonPath("$.windows.length()").value(2));
        mvc.perform(get(PATH).with(jwt().jwt(j -> j.subject(fan(2).toString()))))
                .andExpect(jsonPath("$.predictions").isEmpty());
    }

    @Test
    void concurrentRequestsInsertOnce() throws Exception {
        try (var pool = Executors.newFixedThreadPool(8)) {
            var tasks = IntStream.range(0, 8).mapToObj(n -> pool.submit(() ->
                    mvc.perform(post(PATH).with(jwt().jwt(j -> j.subject(fan(1).toString())))
                            .contentType(APPLICATION_JSON).content(BODY))
                            .andReturn().getResponse().getStatus())).toList();
            var results = new java.util.ArrayList<Integer>();
            for (var task : tasks) results.add(task.get(15, TimeUnit.SECONDS));
            assertThat(results).containsExactlyInAnyOrder(200,409,409,409,409,409,409,409);
        }
        assertThat(picks.state("demo", fan(1)).predictions()).hasSize(1);
    }

    private void awaitBlockedWriter() {
        await().until(() -> db.queryForObject("""
                SELECT EXISTS(SELECT FROM pg_stat_activity WHERE wait_event_type='Lock'
                    AND query LIKE '%krikbuzz.matches%FOR UPDATE%')
                """, Boolean.class));
    }

    @Test
    void deliveryHoldingMatchLockWinsEvenWhenFirstAttemptIsWide() throws Exception {
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(outcomes.next(anyBoolean())).thenAnswer(call -> {
            locked.countDown();
            if (!release.await(20, TimeUnit.SECONDS)) throw new AssertionError("Timeout");
            return WIDE;
        });
        try (var pool = Executors.newFixedThreadPool(2)) {
            var delivery = pool.submit(() -> matches.advance("demo", false));
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
            var request = pool.submit(() -> pick(1, 1, 1, "0-5"));
            try {
                awaitBlockedWriter();
            } finally {
                release.countDown();
            }
            assertThat(delivery.get().legalDelivery()).isFalse();
            assertThatThrownBy(request::get).hasCauseInstanceOf(PredictionConflict.class);
        }
        assertThat(pick(1, 1, 2, "11+").status()).isEqualTo("PENDING");
    }

    @Test
    void predictionHoldingMatchLockCommitsBeforeNoBall() throws Exception {
        try (var pool = Executors.newSingleThreadExecutor()) {
            var ball = tx.execute(status -> {
                pick(1, 1, 1, "0-5");
                var delivery = pool.submit(() -> play(NO_BALL));
                awaitBlockedWriter();
                return delivery;
            });
            assertThat(ball.get().legalDelivery()).isFalse();
        }
        assertThatThrownBy(() -> pick(2, 1, 1, "11+")).isInstanceOf(PredictionConflict.class);
        assertThat(picks.state("demo", fan(1)).predictions()).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"5,0-5,10,3,0", "6,6-10,3,10,3", "10,6-10,3,10,3", "11,11+,0,3,10"})
    void settlesAllBucketPairsExactlyOnceIncludingExtras(int total, String actual, int low, int middle, int high) {
        for (int i = 0; i < 3; i++) pick(i + 1, 1, 1, BUCKETS.get(i));
        play(WIDE);
        for (int i = 0; i < 5; i++) play(i < total - 6 ? DOUBLE : i < total - 1 ? SINGLE : DOT);
        assertThat(picks.leaderboard("demo", null).entries()).isEmpty();
        var last = play(DOT);
        assertThat(last.scoreboard().runs()).isEqualTo(total);
        tx.executeWithoutResult(status -> settlement.finish(last));
        var expected = List.of(low, middle, high);
        for (int i = 0; i < 3; i++) {
            var result = picks.state("demo", fan(i + 1)).predictions().getFirst();
            assertThat(result.status()).isEqualTo("SETTLED");
            assertThat(result.actualBucket()).isEqualTo(actual);
            assertThat(result.points()).isEqualTo(expected.get(i));
            assertThat(result.settledAt()).isNotNull();
        }
        assertThat(picks.leaderboard("demo", null).version()).isOne();
    }

    @Test
    void failedSettlementRollsBackBallAndPoints() {
        pick(1, 1, 1, "0-5");
        for (int i = 0; i < 5; i++) play(DOT);
        db.execute("ALTER TABLE krikbuzz.matches ADD CONSTRAINT fail_settlement CHECK (leaderboard_version=0)");
        try {
            assertThatThrownBy(() -> play(DOT)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(db.queryForObject("SELECT last_seq FROM krikbuzz.matches", Long.class)).isEqualTo(5);
            assertThat(picks.state("demo", fan(1)).predictions().getFirst().status()).isEqualTo("PENDING");
        } finally {
            db.execute("ALTER TABLE krikbuzz.matches DROP CONSTRAINT fail_settlement");
        }
        assertThat(play(DOT).seq()).isEqualTo(6);
        assertThat(picks.leaderboard("demo", null).entries().getFirst().points()).isEqualTo(10);
    }

    @Test
    void openingPicksSurviveTransitionsAndTerminalPartialOversAreVoid() {
        pick(1, 1, 1, "0-5");
        pick(1, 2, 1, "0-5");
        for (int i = 0; i < 10; i++) play(BOWLED);
        assertThatThrownBy(() -> pick(2, 1, 1, "0-5")).isInstanceOf(PredictionConflict.class);
        play(DOT);
        pick(1, 2, 2, "6-10");
        assertThatThrownBy(() -> picks.submit("demo", fan(1), new Pick(1, 1, "11+", 1L)))
                .isInstanceOf(PredictionConflict.class);
        assertThat(pick(1, 1, 1, "6-10").matchCycleId()).isEqualTo(2);
        play(WIDE); // Chase of one ends on the second attempt.
        var results = picks.state("demo", fan(1)).predictions();
        assertThat(results).extracting(PredictionService.Prediction::status)
                .containsExactly("PENDING", "VOID", "VOID", "SETTLED");
        assertThat(results.subList(1, 3)).allSatisfy(p -> {
            assertThat(p.points()).isZero();
            assertThat(p.actualBucket()).isNull();
            assertThat(p.settledAt()).isNotNull();
        });
        for (int i = 0; i < 6; i++) play(SINGLE);
        var leader = picks.leaderboard("demo", fan(1)).entries().getFirst();
        assertThat(leader.points()).isEqualTo(20);
        assertThat(leader.correct()).isEqualTo(2);
        assertThat(leader.settled()).isEqualTo(2);
        assertThat(leader.mine()).isTrue();
    }

    @Test
    void deterministicPublicRankingAndRealtimeInvalidationPreserveBallOrder() throws Exception {
        pick(3, 1, 1, "0-5");
        pick(1, 1, 1, "0-5");
        pick(2, 1, 1, "6-10");
        play(SINGLE);
        try (var viewer = new Viewer(port, "demo", 0)) {
            viewer.expect(1);
            for (int i = 0; i < 6; i++) play(DOT);
            long cursor = 1;
            boolean received = false;
            for (int n = 0; n < 7; n++) {
                var message = viewer.next();
                if (message.path("type").asText().equals("leaderboard")) {
                    assertThat(message.has("seq")).isFalse();
                    assertThat(message.path("version").asLong()).isOne();
                    received = true;
                } else {
                    assertThat(message.path("seq").asLong()).isEqualTo(++cursor);
                }
            }
            assertThat(cursor).isEqualTo(7);
            assertThat(received).isTrue();
        }
        var response = mvc.perform(get(BOARD)).andExpect(status().isOk()).andReturn().getResponse();
        var rows = json.readTree(response.getContentAsByteArray()).path("entries");
        assertThat(rows).extracting(row -> row.path("name").asText())
                .containsExactly("Player 1", "Player 3", "Player 2");
        assertThat(rows.get(0).fieldNames()).toIterable().containsExactlyInAnyOrder(
                "rank", "name", "points", "correct", "settled", "mine");
        assertThat(rows.get(0).path("mine").asBoolean()).isFalse();
        try (var resumed = new Viewer(port, "demo", 5)) {
            resumed.expect(6);
            resumed.expect(7);
        }
    }
}
