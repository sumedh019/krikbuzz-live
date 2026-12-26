package com.krikbuzz.live.match;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static com.krikbuzz.live.match.Outcome.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"simulation.enabled=false", "simulation.interval-ms=60000",
        "ADMIN_EMAIL=", "ADMIN_PASSWORD=", "ADMIN_NAME="})
@Testcontainers
@AutoConfigureMockMvc
@Import(MatchIntegrationTest.Listener.class)
class MatchIntegrationTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> database = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void key(DynamicPropertyRegistry registry) {
        String secret = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
        registry.add("auth.jwt-secret", () -> secret);
    }

    static class Listener {
        final List<BallEvent> events = new CopyOnWriteArrayList<>();

        @Autowired DataSource dataSource;

        @EventListener
        void capture(BallEvent ball) throws SQLException {
            // An independent PostgreSQL connection cannot see an uncommitted delivery.
            try (var connection = dataSource.getConnection();
                 var query = connection.prepareStatement(
                         "SELECT count(*) FROM krikbuzz.deliveries WHERE match_id=? AND seq=?")) {
                query.setString(1, ball.matchId());
                query.setLong(2, ball.seq());
                try (var rows = query.executeQuery()) {
                    rows.next();
                    assertThat(rows.getInt(1)).isOne();
                }
            }
            events.add(ball);
        }
    }

    @Autowired MatchService service;
    @Autowired Listener listener;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @MockitoBean OutcomeSource outcomes;

    @BeforeEach
    void freshDemo() {
        // Isolated Testcontainers database. Recreate only the demo fixture between test cases.
        db.execute("TRUNCATE krikbuzz.teams CASCADE");
        new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V4__seed_demo.sql"))
                .execute(db.getDataSource());
        listener.events.clear();
        when(outcomes.next(anyBoolean())).thenReturn(SINGLE);
    }

    @Test
    void initialScoreAndReplayContract() throws Exception {
        mvc.perform(get("/api/matches")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("demo")).andExpect(jsonPath("$[0].seq").value(0))
                .andExpect(jsonPath("$[0].scoreboard.battingTeam").value("India"))
                .andExpect(jsonPath("$[0].scoreboard.bowlingTeam").value("Australia"));
        String path = "/api/matches/demo/balls";
        mvc.perform(get(path)).andExpect(content().string("{\"balls\":[]}"));
        when(outcomes.next(anyBoolean())).thenReturn(WIDE, NO_BALL, FOUR);
        var first = service.advance("demo", false);
        assertThat(first.ball()).isOne();
        assertThat(db.queryForObject("SELECT started FROM krikbuzz.overs WHERE number=1", Boolean.class)).isTrue();
        service.advance("demo", false);
        var third = service.advance("demo", false);
        assertThat(third.freeHit()).isTrue();
        assertThat(third.scoreboard().runs()).isEqualTo(6);
        assertThat(third.scoreboard().legalBalls()).isOne();
        var result = mvc.perform(get(path).param("since", "1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.balls.length()").value(2))
                .andExpect(jsonPath("$.balls[0].seq").value(2)).andReturn().getResponse();
        var replay = json.readTree(result.getContentAsByteArray()).at("/balls/1");
        assertThat(json.treeToValue(replay, BallEvent.class)).isEqualTo(third);
        assertThat(listener.events.getLast()).isEqualTo(third);
        mvc.perform(get(path).param("since","3")).andExpect(content().string("{\"balls\":[]}"));
        for (String invalid : List.of("", "-1", "1.0", "abc", "9223372036854775808")) {
            mvc.perform(get(path).param("since", invalid)).andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/matches/missing/balls")).andExpect(status().isNotFound());
        mvc.perform(post("/api/matches/missing/simulate").with(user("a").roles("ADMIN")))
                .andExpect(status().isNotFound());
    }

    @Test
    void replaySpansPagesWithoutHoldingATransactionOrChasingNewCommits() {
        for (int n = 0; n < 130; n++) service.advance("demo", false);
        var received = new java.util.ArrayList<Long>();
        service.replay("demo", 1, event -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                    .isActualTransactionActive()).isFalse();
            if (received.isEmpty()) service.advance("demo", false);
            try {
                received.add(json.readTree(event).get("seq").asLong());
            } catch (java.io.IOException invalid) {
                throw new AssertionError(invalid);
            }
        });
        assertThat(received).containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(2, 130).boxed().toList());
        assertThat(service.matches().getFirst().seq()).isEqualTo(131);
    }

    @Test
    void concurrentCallsPublishInOrderAndDoNotSkipOrOverwrite() throws Exception {
        var path = "/api/matches/demo/simulate";
        try (var pool = Executors.newFixedThreadPool(8)) {
            var futures = IntStream.range(0, 24).mapToObj(n -> pool.submit(() ->
                    mvc.perform(post(path).with(user("a").roles("ADMIN")))
                            .andExpect(status().isOk()).andReturn())).toList();
            for (var future : futures) future.get(30, TimeUnit.SECONDS);
        }
        var expected = java.util.stream.LongStream.rangeClosed(1, 24).boxed().toList();
        assertThat(listener.events).extracting(BallEvent::seq).containsExactlyElementsOf(expected);
        assertThat(db.queryForList("SELECT seq FROM krikbuzz.deliveries ORDER BY seq", Long.class))
                .containsExactlyElementsOf(expected);
        assertThat(service.matches().getFirst().scoreboard().runs()).isEqualTo(24);
        assertThat(db.queryForObject("SELECT count(*) FROM krikbuzz.overs WHERE completed AND runs=6",
                Integer.class)).isEqualTo(4);
    }

    @Test
    void competingScheduledTicksShareOneDeadline() throws Exception {
        try (var pool = Executors.newFixedThreadPool(4)) {
            var ticks = IntStream.range(0, 4).mapToObj(n ->
                    pool.submit(() -> service.advance("demo", true))).toList();
            int generated = 0;
            for (var tick : ticks) {
                if (tick.get(10, TimeUnit.SECONDS) != null) generated++;
            }
            assertThat(generated).isOne();
            assertThat(service.advance("demo", false).seq()).isEqualTo(2);
        }
    }

    @Test
    void failureAtFinalInsertRollsBackScoreAndSequenceAndDoesNotPublish() {
        db.execute("ALTER TABLE krikbuzz.deliveries ADD CONSTRAINT test_abort CHECK (seq <> 1)");
        try {
            assertThatThrownBy(() -> service.advance("demo", false)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(listener.events).isEmpty();
            assertThat(db.queryForObject("SELECT count(*) FROM krikbuzz.commentary", Integer.class)).isZero();
            var match = service.matches().getFirst();
            assertThat(match.seq()).isZero();
            assertThat(match.scoreboard().runs()).isZero();
            assertThat(db.queryForObject("SELECT count(*) FROM krikbuzz.overs WHERE started", Integer.class)).isZero();
        } finally {
            db.execute("ALTER TABLE krikbuzz.deliveries DROP CONSTRAINT test_abort");
        }
        assertThat(service.advance("demo", false).seq()).isOne();
    }

    @Test
    void allOutThenChaseThenNewCyclePreservesHistory() {
        when(outcomes.next(anyBoolean())).thenReturn(BOWLED);
        for (int n = 0; n < 10; n++) service.advance("demo", false);
        var first = listener.events.getLast();
        assertThat(first.scoreboard().inningsComplete()).isTrue();
        when(outcomes.next(anyBoolean())).thenReturn(WIDE, SINGLE);
        var chase = service.advance("demo", false);
        assertThat(chase.innings()).isEqualTo(2);
        assertThat(chase.scoreboard().target()).isOne();
        assertThat(chase.scoreboard().result()).isEqualTo("Australia won by 10 wickets");
        assertThat(db.queryForObject("""
                SELECT started AND NOT completed AND runs=1 FROM krikbuzz.overs WHERE innings_id=? AND number=1
                """, Boolean.class, chase.inningsId())).isTrue();
        var next = service.advance("demo", false);
        assertThat(next.matchCycleId()).isEqualTo(2);
        assertThat(next.innings()).isOne();
        assertThat(next.seq()).isEqualTo(12);
        assertThat(next.scoreboard().runs()).isOne();
        assertThat(List.of(first.inningsId(), chase.inningsId(), next.inningsId())).doesNotHaveDuplicates();
        assertThat(db.queryForObject("SELECT count(*) FROM krikbuzz.deliveries", Integer.class)).isEqualTo(12);
    }
}
