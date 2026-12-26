package com.krikbuzz.live;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class FlywayMigrationTest {
    @Container
    final PostgreSQLContainer<?> database = new PostgreSQLContainer<>("postgres:17-alpine")
            .withUsername("krikbuzz");

    // Each boot loads application.yml and creates a new pool against the same database.
    private void boot(Consumer<JdbcTemplate> check) {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class))
                .withPropertyValues("POSTGRES_USER=" + database.getUsername(),
                        "POSTGRES_PASSWORD=" + database.getPassword(),
                        "spring.datasource.url=" + database.getJdbcUrl())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var db = new JdbcTemplate(context.getBean(DataSource.class));
                    assertThat(db.queryForObject("SELECT current_user", String.class)).isEqualTo("krikbuzz");
                    assertThat(db.queryForList("""
                            SELECT schemaname FROM pg_tables WHERE tablename='flyway_schema_history'
                            """, String.class)).containsExactly("public");
                    assertThat(db.queryForList("""
                            SELECT version FROM public.flyway_schema_history WHERE success ORDER BY installed_rank
                            """, String.class)).startsWith("1", "2", "3", "4", "5", "6", "7", "8");
                    check.accept(db);
                });
    }

    private UUID createFan(JdbcTemplate db) {
        UUID fan = UUID.randomUUID();
        db.update("""
                INSERT INTO krikbuzz.users(id,email,name,password_hash,role)
                VALUES (?,'fan@example.org','Fan','!','FAN')
                """, fan);
        return fan;
    }

    @Test
    void freshInstallAndRestartKeepOnePublicHistoryAndExistingChat() {
        boot(db -> {
            db.update("INSERT INTO krikbuzz.chat_heads(match_id,last_id) VALUES ('demo',1)");
            db.update("""
                    INSERT INTO krikbuzz.chat_messages(match_id,id,user_id,name,body)
                    VALUES ('demo',1,?,'Fan','Great catch!')
                    """, createFan(db));
        });
        boot(db -> assertThat(db.queryForObject("""
                SELECT body FROM krikbuzz.chat_messages WHERE match_id='demo' AND id=1
                """, String.class)).isEqualTo("Great catch!"));
    }

    @Test
    void upgradeBackfillsOnlySettledPicksAndRestartDoesNotDoubleCount() {
        var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
        Flyway.configure().dataSource(source).defaultSchema("public").target("7").load().migrate();
        var legacy = new JdbcTemplate(source);
        UUID fan = createFan(legacy);
        legacy.update("""
                INSERT INTO krikbuzz.predictions(user_id,match_id,cycle_id,innings,over_number,bucket,
                                                 actual_bucket,status,points,settled_at)
                VALUES (?,'demo',1,1,1,'6-10','6-10','SETTLED',10,now()),
                       (?,'demo',2,1,1,'6-10','11+','SETTLED',3,now()),
                       (?,'demo',2,1,2,'6-10',NULL,'VOID',0,now()),
                       (?,'demo',2,2,1,'6-10',NULL,'PENDING',0,NULL)
                """, fan, fan, fan, fan);
        for (int i = 0; i < 2; i++) {
            boot(db -> assertThat(db.queryForMap("SELECT * FROM krikbuzz.standings WHERE user_id=?", fan))
                    .containsEntry("points", 13L).containsEntry("settled", 2L).containsEntry("correct", 1L));
        }
    }

    @Test
    void upgradeFromLegacyV5PreservesPredictionsAndAddsChat() {
        // Reproduce the original first startup without setting a Flyway schema.
        var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
        var legacy = new JdbcTemplate(source);
        assertThat(legacy.queryForObject("SELECT current_schema()", String.class)).isEqualTo("public");
        assertThat(Flyway.configure().dataSource(source).target("5").load().migrate().migrationsExecuted).isEqualTo(5);
        assertThat(legacy.queryForObject("SELECT current_schema()", String.class)).isEqualTo("krikbuzz");
        UUID fan = createFan(legacy);
        legacy.update("""
                INSERT INTO krikbuzz.predictions(user_id,match_id,cycle_id,innings,over_number,bucket)
                VALUES (?,'demo',1,1,1,'6-10')
                """, fan);

        boot(db -> {
            assertThat(db.queryForObject("SELECT bucket FROM krikbuzz.predictions WHERE user_id=?",
                    String.class, fan)).isEqualTo("6-10");
            assertThat(db.queryForObject("SELECT count(*) FROM krikbuzz.chat_messages", Long.class)).isZero();
        });
    }
}
