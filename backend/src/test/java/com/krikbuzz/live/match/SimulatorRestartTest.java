package com.krikbuzz.live.match;

import com.krikbuzz.live.KrikbuzzLiveApplication;
import com.krikbuzz.live.ai.CommentaryWorker;
import com.krikbuzz.live.websocket.Viewer;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Testcontainers
class SimulatorRestartTest {
    @Container
    static final PostgreSQLContainer<?> database = new PostgreSQLContainer<>("postgres:17-alpine");

    private ConfigurableApplicationContext boot(boolean automatic) {
        return new SpringApplicationBuilder(KrikbuzzLiveApplication.class)
                .initializers(context -> context.getEnvironment().getPropertySources().addFirst(
                        new org.springframework.core.env.MapPropertySource("test", Map.of(
                                "spring.datasource.url", database.getJdbcUrl(),
                                "spring.datasource.username", database.getUsername(),
                                "spring.datasource.password", database.getPassword(),
                                "auth.jwt-secret", Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32)),
                                "ADMIN_EMAIL", "", "ADMIN_PASSWORD", "", "ADMIN_NAME", "",
                                "server.port", 0, "simulation.enabled", automatic, "simulation.interval-ms", 250))))
                .run();
    }

    private static int port(ConfigurableApplicationContext context) {
        return ((WebServerApplicationContext) context).getWebServer().getPort();
    }

    @Test
    void scheduledAttemptsSurviveCompleteContextRestart() throws Exception {
        long cursor;
        var fan = java.util.UUID.randomUUID();
        try (var first = boot(true)) {
            try (var viewer = new Viewer(port(first), "demo", 0)) {
                cursor = viewer.expect(1).path("seq").asLong();
            }
            var db = first.getBean(JdbcTemplate.class);
            await().atMost(Duration.ofSeconds(15)).until(() ->
                    db.queryForObject("SELECT count(*) FROM krikbuzz.deliveries", Integer.class) >= 4);
            db.update("""
                    INSERT INTO krikbuzz.users(id,email,name,password_hash,role)
                    VALUES (?, 'fan@example.org', 'Fan', '!', 'FAN')
                    """, fan);
            db.update("""
                    INSERT INTO krikbuzz.predictions(user_id,match_id,cycle_id,innings,over_number,bucket)
                    VALUES (?, 'demo', 1, 2, 1, '0-5')
                    """, fan);
            var gaps = db.queryForList("""
                    SELECT extract(epoch FROM delivered_at-lag(delivered_at) OVER (ORDER BY seq))
                    FROM krikbuzz.deliveries ORDER BY seq LIMIT 3 OFFSET 1
                    """, Double.class);
            assertThat(gaps).allSatisfy(gap -> assertThat(gap).isBetween(0.249, 3.0));
        }
        try (var second = boot(false)) {
            assertThat(second.getBean(JdbcTemplate.class).queryForObject("""
                    SELECT status FROM krikbuzz.predictions
                    WHERE user_id=? AND match_id='demo' AND cycle_id=1 AND innings=2 AND over_number=1
                    """, String.class, fan)).isEqualTo("PENDING");
            second.getBean(CommentaryWorker.class).processOne();
            assertThat(second.getBean(JdbcTemplate.class).queryForObject("""
                    SELECT source FROM krikbuzz.commentary WHERE seq=1 AND attempts=1 AND available_at IS NULL
                    """, String.class)).isEqualTo("FALLBACK");
            var service = second.getBean(MatchService.class);
            var before = service.matches().getFirst();
            assertThat(before.seq()).isGreaterThanOrEqualTo(4L);
            var next = service.advance("demo", false);
            assertThat(next.seq()).isEqualTo(before.seq() + 1);
            assertThat(next.scoreboard().runs()).isEqualTo(before.scoreboard().runs() + next.runs() + next.extras());
            try (var viewer = new Viewer(port(second), "demo", cursor)) {
                for (long seq = cursor + 1; seq <= next.seq(); seq++) viewer.expect(seq);
            }
            assertThat(next.inningsId()).isEqualTo(before.scoreboard().inningsId());
        }
    }
}
