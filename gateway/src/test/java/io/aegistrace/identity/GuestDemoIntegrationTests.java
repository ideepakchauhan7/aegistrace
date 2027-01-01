package io.aegistrace.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class GuestDemoIntegrationTests {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.7-alpine");

    @DynamicPropertySource
    static void config(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("aegistrace.bootstrap-token", () -> "test-bootstrap-token-at-least-32-characters");
        properties.add("aegistrace.demo.enabled", () -> "true");
        properties.add("aegistrace.demo.downstream-url", () -> "http://localhost:8081/mcp");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void guestSessionsAreScopedExpiringAndQuotaLimited() throws Exception {
        JsonNode first = create("192.0.2.10");
        JsonNode second = create("192.0.2.10");
        String developer = first.get("developerToken").asText();
        String reviewer = first.get("reviewerToken").asText();
        assertThat(first.get("workspaceId").asText()).isNotEqualTo(second.get("workspaceId").asText());
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + developer))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/ledger/verify").header("Authorization", "Bearer " + reviewer))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/evaluations/suite?seed=7")
                        .header("Authorization", "Bearer " + reviewer))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(get("/api/v1/workspaces").header("Authorization", "Bearer " + developer))
                .andExpect(status().isForbidden());
        for (int i = 2; i < 10; i++) {
            create("192.0.2.10");
        }
        mvc.perform(post("/api/v1/demo/sessions").header("X-Real-IP", "192.0.2.10"))
                .andExpect(status().isTooManyRequests());
        UUID session = jdbc.queryForObject("""
                SELECT id FROM aegistrace.guest_session WHERE tenant_id =
                (SELECT tenant_id FROM aegistrace.workspace WHERE id = ?)
                """, UUID.class, UUID.fromString(first.get("workspaceId").asText()));
        jdbc.update("UPDATE aegistrace.guest_session SET request_count = 80 WHERE id = ?", session);
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + developer))
                .andExpect(status().isUnauthorized());
        jdbc.update("UPDATE aegistrace.api_credential SET expires_at = now() - interval '1 second' WHERE guest_session_id = ?",
                session);
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + reviewer))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredGuestCleanupStillAllowsNewSessions() throws Exception {
        JsonNode expired = create("192.0.2.20");
        UUID workspace = UUID.fromString(expired.get("workspaceId").asText());
        UUID tenant = jdbc.queryForObject("SELECT tenant_id FROM aegistrace.workspace WHERE id = ?",
                UUID.class, workspace);
        jdbc.update("UPDATE aegistrace.guest_session SET expires_at = now() - interval '25 hours' WHERE tenant_id = ?",
                tenant);

        JsonNode current = create("192.0.2.21");
        assertThat(current.get("workspaceId").asText()).isNotEqualTo(expired.get("workspaceId").asText());
        Integer remaining = jdbc.queryForObject("SELECT count(*) FROM aegistrace.tenant WHERE id = ?",
                Integer.class, tenant);
        assertThat(remaining).isZero();
        UUID currentTenant = jdbc.queryForObject("SELECT tenant_id FROM aegistrace.workspace WHERE id = ?",
                UUID.class, UUID.fromString(current.get("workspaceId").asText()));
        assertThatThrownBy(() -> jdbc.update("DELETE FROM aegistrace.policy_version WHERE tenant_id = ?",
                currentTenant)).hasStackTraceContaining("Policy versions are immutable");
    }

    private JsonNode create(String address) throws Exception {
        String body = mvc.perform(post("/api/v1/demo/sessions").header("X-Real-IP", address))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }
}
