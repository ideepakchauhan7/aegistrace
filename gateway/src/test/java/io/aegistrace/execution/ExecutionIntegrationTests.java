package io.aegistrace.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.aegistrace.execution.ExecutionService.Rejected;
import io.aegistrace.identity.AuthenticatedActor;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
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
class ExecutionIntegrationTests {

    private static final String BOOTSTRAP = "test-bootstrap-token-at-least-32-characters";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.7-alpine");

    @DynamicPropertySource
    static void configuration(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("aegistrace.bootstrap-token", () -> BOOTSTRAP);
        properties.add("aegistrace.execution.max-calls-per-minute", () -> 3);
        properties.add("aegistrace.execution.max-concurrent-calls", () -> 1);
        properties.add("aegistrace.execution.max-active-runs", () -> 2);
        properties.add("aegistrace.execution.max-calls-per-run", () -> 2);
        properties.add("aegistrace.execution.max-argument-bytes", () -> 64);
        properties.add("aegistrace.execution.max-response-bytes", () -> 256);
        properties.add("aegistrace.execution.max-run-duration", () -> "10m");
        properties.add("aegistrace.execution.max-call-duration", () -> "5s");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ExecutionService execution;
    @Autowired JdbcTemplate jdbc;

    @Test
    void runBudgetsAreBoundToPrincipalAndExpire() throws Exception {
        Provisioned first = provision();
        Provisioned other = provision();
        assertThatThrownBy(() -> execution.reserve(first.actor(), null, 2, Map.of()))
                .isInstanceOf(Rejected.class).hasMessageContaining("requires a run ID");
        assertThatThrownBy(() -> execution.reserve(first.actor(), null, null,
                Map.of("payload", "x".repeat(128))))
                .isInstanceOf(Rejected.class).hasMessageContaining("Argument size budget");

        JsonNode started = json.readTree(mvc.perform(post("/api/v1/runs")
                        .header("Authorization", "Bearer " + first.token()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        UUID runId = UUID.fromString(started.get("id").asText());
        assertThat(started.get("maxCalls").asInt()).isEqualTo(2);
        execution.startRun(first.actor());
        mvc.perform(post("/api/v1/runs").header("Authorization", "Bearer " + first.token()))
                .andExpect(status().isTooManyRequests());
        JsonNode auditor = json.readTree(mvc.perform(post("/api/v1/memberships")
                        .header("Authorization", "Bearer " + first.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("workspaceId", first.actor().workspaceId(),
                                "name", "auditor", "kind", "USER", "role", "AUDITOR"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        mvc.perform(post("/api/v1/runs").header("Authorization", "Bearer " + auditor.get("token").asText()))
                .andExpect(status().isForbidden());
        assertThatThrownBy(() -> execution.reserve(other.actor(), runId.toString(), 2, Map.of()))
                .isInstanceOf(Rejected.class).hasMessageContaining("Run not found");

        for (int call = 0; call < 2; call++) {
            ExecutionService.Reservation reservation = execution.reserve(first.actor(), runId.toString(), 2, Map.of());
            execution.release(reservation.id());
        }
        assertThatThrownBy(() -> execution.reserve(first.actor(), runId.toString(), 2, Map.of()))
                .isInstanceOf(Rejected.class).hasMessageContaining("Run call budget");

        jdbc.update("UPDATE aegistrace.execution_run SET expires_at = clock_timestamp() - interval '1 second' "
                + "WHERE id = ?", runId);
        assertThatThrownBy(() -> execution.reserve(first.actor(), runId.toString(), 2, Map.of()))
                .isInstanceOf(Rejected.class).hasMessageContaining("Run duration budget");
        assertThat(execution.startRun(first.actor()).id()).isNotEqualTo(runId);

        assertThat(execution.responseTooLarge(CallToolResult.builder()
                .addContent(TextContent.builder("x".repeat(1000)).build()).build())).isTrue();
        assertThat(execution.responseTooLarge(CallToolResult.builder()
                .addContent(TextContent.builder("ready").build()).build())).isFalse();
    }

    @Test
    void concurrentReservationsAndRateWindowAreAtomic() throws Exception {
        Provisioned provisioned = provision();
        AuthenticatedActor actor = provisioned.actor();
        CountDownLatch start = new CountDownLatch(1);
        List<Object> outcomes;
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<Object> first = pool.submit(() -> reserveAfter(start, actor));
            Future<Object> second = pool.submit(() -> reserveAfter(start, actor));
            start.countDown();
            outcomes = List.of(first.get(), second.get());
        }
        assertThat(outcomes.stream().filter(ExecutionService.Reservation.class::isInstance)).hasSize(1);
        assertThat(outcomes.stream().filter(String.class::isInstance).toList())
                .containsExactly("Agent concurrency limit exceeded");

        ExecutionService.Reservation held = (ExecutionService.Reservation) outcomes.stream()
                .filter(ExecutionService.Reservation.class::isInstance).findFirst().orElseThrow();
        JsonNode workspace = json.readTree(mvc.perform(post("/api/v1/workspaces")
                        .header("Authorization", "Bearer " + provisioned.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("slug", "secondary", "name", "Secondary"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        UUID secondWorkspaceId = UUID.fromString(workspace.get("id").asText());
        mvc.perform(post("/api/v1/memberships").header("Authorization", "Bearer " + provisioned.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("workspaceId", secondWorkspaceId,
                                "principalId", actor.principalId(), "role", "ADMINISTRATOR"))))
                .andExpect(status().isCreated());
        AuthenticatedActor samePrincipalElsewhere = new AuthenticatedActor(actor.tenantId(), secondWorkspaceId,
                actor.principalId(), null, actor.role(), actor.kind(), false);
        assertThatThrownBy(() -> execution.reserve(samePrincipalElsewhere, null, null, Map.of()))
                .isInstanceOf(Rejected.class).hasMessageContaining("concurrency limit");
        jdbc.update("UPDATE aegistrace.execution_reservation SET expires_at = clock_timestamp() - interval '1 second' "
                + "WHERE id = ?", held.id());
        ExecutionService.Reservation recovered = execution.reserve(samePrincipalElsewhere, null, null, Map.of());
        execution.release(recovered.id());
        ExecutionService.Reservation third = execution.reserve(actor, null, null, Map.of());
        execution.release(third.id());
        assertThatThrownBy(() -> execution.reserve(actor, null, null, Map.of()))
                .isInstanceOf(Rejected.class).hasMessageContaining("rate limit");

        jdbc.update("""
                UPDATE aegistrace.execution_agent_state
                SET window_started_at = clock_timestamp() - interval '61 seconds'
                WHERE tenant_id = ? AND principal_id = ?
                """, actor.tenantId(), actor.principalId());
        ExecutionService.Reservation renewed = execution.reserve(actor, null, null, Map.of());
        execution.release(renewed.id());
    }

    private Object reserveAfter(CountDownLatch start, AuthenticatedActor actor) throws InterruptedException {
        start.await();
        try {
            return execution.reserve(actor, null, null, Map.of());
        } catch (Rejected exception) {
            return exception.getMessage();
        }
    }

    private Provisioned provision() throws Exception {
        String slug = "run-" + UUID.randomUUID().toString().substring(0, 8);
        JsonNode tenant = json.readTree(mvc.perform(post("/api/v1/tenants")
                        .header("Authorization", "Bearer " + BOOTSTRAP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("slug", slug, "name", slug, "adminName", "owner"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        AuthenticatedActor actor = new AuthenticatedActor(UUID.fromString(tenant.get("tenantId").asText()),
                UUID.fromString(tenant.get("workspaceId").asText()),
                UUID.fromString(tenant.get("principalId").asText()), null, "ADMINISTRATOR", "USER", false);
        return new Provisioned(actor, tenant.get("token").asText());
    }

    private record Provisioned(AuthenticatedActor actor, String token) { }
}
