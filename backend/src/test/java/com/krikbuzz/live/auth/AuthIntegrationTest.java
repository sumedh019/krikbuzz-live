package com.krikbuzz.live.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers
@SpringBootTest(properties = {"simulation.enabled=false", "ADMIN_EMAIL=", "ADMIN_NAME=", "ADMIN_PASSWORD=", "auth.token-lifetime=PT1H"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(AuthIntegrationTest.Routes.class)
class AuthIntegrationTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> database = new PostgreSQLContainer<>("postgres:17-alpine");

    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String SIMULATE = "/api/matches/demo/simulate";

    private static final String SECRET = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("auth.jwt-secret", () -> SECRET);
    }

    @RestController
    static class Routes {
        @PostMapping({"/api/matches/{id}/ask", "/other"})
        String write() { return "allowed"; }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    @Autowired AdminProvisioner admin;

    private ResultActions signup(String email, String password, String name) throws Exception {
        return mvc.perform(post("/api/auth/signup").contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", email, "password", password,
                        "name", name, "role", "ADMIN"))));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", email, "password", password))));
    }

    private JsonNode success(ResultActions result) throws Exception {
        return json.readTree(result.andExpect(status().isOk()).andExpect(header().doesNotExist("Set-Cookie"))
                .andReturn().getResponse().getContentAsByteArray());
    }

    @Test
    void signupAndLoginReturnOnlySafeFieldsAndIgnoreRole() throws Exception {
        var registered = success(signup("  Fan@Example.COM ", PASSWORD, " Fan "));
        assertThat(registered.size()).isEqualTo(2);
        assertThat(registered.path("token").asText()).isNotBlank();
        var profile = registered.path("user");
        assertThat(profile.size()).isEqualTo(4);
        var id = UUID.fromString(profile.path("id").asText());
        assertThat(profile.path("email").asText()).isEqualTo("fan@example.com");
        assertThat(profile.path("name").asText()).isEqualTo("Fan");
        assertThat(profile.path("role").asText()).isEqualTo("FAN");
        var hash = jdbc.queryForObject("select password_hash from krikbuzz.users where id = ?", String.class, id);
        assertThat(hash).startsWith("$2").isNotEqualTo(PASSWORD);
        assertThat(passwords.matches(PASSWORD, hash)).isTrue();
        assertThat(success(login(" FAN@example.com ", PASSWORD)).get("user")).isEqualTo(profile);
        signup("fan@example.com", PASSWORD, "Other").andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Email already registered"));
    }

    @Test
    void simultaneousRegistrationsCreateOneAccount() throws Exception {
        var start = new CyclicBarrier(2);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> registerTogether(start, "race@example.com"));
            var second = threads.submit(() -> registerTogether(start, " RACE@EXAMPLE.COM "));
            assertThat(new int[]{first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(jdbc.queryForObject("select count(*) from krikbuzz.users where email = 'race@example.com'",
                Integer.class)).isOne();
    }

    private int registerTogether(CyclicBarrier start, String email) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        return signup(email, PASSWORD, "Race").andReturn().getResponse().getStatus();
    }

    @ParameterizedTest
    @CsvSource({"invalid,abcdefgh,Fan", "valid@example.com,short,Fan", "valid@example.com,abcdefgh,'  '"})
    void rejectsInvalidInput(String email, String password, String name) throws Exception {
        signup(email, password, name).andExpect(status().isBadRequest())
                .andExpect(content().string("{\"error\":\"Invalid request\"}"));
    }

    @Test
    void malformedOrIncompletePayloadsReturnSafeErrors() throws Exception {
        for (String body : new String[]{"{", "{}", "{\"email\":false,\"password\":null}"}) {
            mvc.perform(post("/api/auth/signup").contentType(APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(content().string("{\"error\":\"Invalid request\"}"));
        }
        mvc.perform(post("/api/auth/signup").contentType(APPLICATION_JSON)
                        .content("""
                                {"email":"bad@example.com","name":"Test","password":12345678}
                                """))
                .andExpect(status().isBadRequest());
        signup("bad@example.com", PASSWORD, "Bad\0Name").andExpect(status().isBadRequest());
    }

    @Test
    void bcryptLimitIsMeasuredInUtf8Bytes() throws Exception {
        signup("large@example.com", "é".repeat(37), "Fan").andExpect(status().isBadRequest());
        signup("limit@example.com", "é".repeat(36), "Fan").andExpect(status().isOk());
        login("limit@example.com", "é".repeat(37)).andExpect(status().isUnauthorized());
    }

    @Test
    void wrongPasswordAndUnknownAccountAreIndistinguishable() throws Exception {
        signup("known@example.com", PASSWORD, "Fan").andExpect(status().isOk());
        for (String email : new String[]{"known@example.com", "missing@example.com"}) {
            login(email, UUID.randomUUID().toString()).andExpect(status().isUnauthorized())
                    .andExpect(content().string("{\"error\":\"Invalid email or password\"}"));
        }
    }

    @Test
    void publicReadsAndDefaultDeny() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(content().string("{\"status\":\"ok\"}"));
        for (String path : new String[]{"/api/matches", "/api/matches/demo/balls?since=2",
                "/api/matches/demo/leaderboard"}) {
            mvc.perform(get(path)).andExpect(status().isOk());
        }
        mvc.perform(post("/other").with(user("admin").roles("ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/health")).andExpect(status().isUnauthorized());
    }

    @Test
    void bearerUsesCurrentDatabaseRoleAndRejectsInvalidOrMissingTokens() throws Exception {
        var fan = success(signup("viewer@example.com", PASSWORD, "Viewer"));
        String token = fan.path("token").asText();
        for (String action : new String[]{"chat", "ask", "predictions"}) {
            String path = "/api/matches/demo/" + action;
            mvc.perform(post(path)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("Authentication required"));
            var request = post(path).header("Authorization", "Bearer " + token);
            if (action.equals("predictions")) {
                request.contentType(APPLICATION_JSON).content("""
                        {"innings":2,"over":1,"bucket":"6-10"}
                        """);
            }
            if (action.equals("chat")) {
                mvc.perform(request.contentType(APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
            } else {
                mvc.perform(request).andExpect(status().isOk());
            }
        }
        mvc.perform(post(SIMULATE)).andExpect(status().isUnauthorized());
        mvc.perform(post(SIMULATE).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Access denied"));
        var past = Clock.offset(Clock.systemUTC(), Duration.ofHours(-2));
        String expired = new Tokens(SECRET, Duration.ofHours(1), past)
                .issue(UUID.fromString(fan.at("/user/id").asText()));
        for (String invalid : new String[]{"broken", "invalid token", token + "junk", expired}) {
            mvc.perform(post(SIMULATE).header("Authorization", "Bearer " + invalid))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").exists());
        }
        jdbc.update("update krikbuzz.users set role='ADMIN' where email='viewer@example.com'");
        mvc.perform(post(SIMULATE).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        jdbc.update("delete from krikbuzz.predictions where user_id=?", UUID.fromString(fan.at("/user/id").asText()));
        jdbc.update("delete from krikbuzz.users where email='viewer@example.com'");
        mvc.perform(post(SIMULATE).header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
    }

    @Test
    void optionalProvisioningIsIdempotentAndCannotPromoteFans() throws Exception {
        admin.provision("", "", "");
        assertThatThrownBy(() -> admin.provision("partial@example.com", "", "Admin"))
                .isInstanceOf(IllegalStateException.class);
        admin.provision("Admin@example.com", PASSWORD, "Original");
        admin.provision("admin@example.com", UUID.randomUUID().toString(), "Replacement");
        var account = success(login("admin@example.com", PASSWORD));
        assertThat(account.at("/user/role").asText()).isEqualTo("ADMIN");
        assertThat(account.at("/user/name").asText()).isEqualTo("Original");
        mvc.perform(post(SIMULATE).header("Authorization", "Bearer " + account.get("token").asText()))
                .andExpect(status().isOk());
        signup("existing@example.com", PASSWORD, "Fan").andExpect(status().isOk());
        assertThatThrownBy(() -> admin.provision("Existing@example.com", PASSWORD, "Admin"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(success(login("existing@example.com", PASSWORD)).at("/user/role").asText()).isEqualTo("FAN");
    }
}
