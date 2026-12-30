package io.aegistrace.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.aegistrace.execution.ExecutionService;
import io.aegistrace.identity.AuthenticatedActor;
import io.aegistrace.policy.PolicyDecision;
import io.aegistrace.policy.PolicyDefinition.Effect;
import io.aegistrace.policy.PolicyService;
import io.aegistrace.ledger.LedgerService.Outcome;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
class LedgerIntegrationTests {

    private static final String BOOTSTRAP = "test-bootstrap-token-at-least-32-characters";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.7-alpine");

    @DynamicPropertySource
    static void configuration(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("aegistrace.bootstrap-token", () -> BOOTSTRAP);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired LedgerService ledger;
    @Autowired ExecutionService execution;
    @Autowired PolicyService policies;

    @Test
    void recordsRunsDecisionsIntentsAndSanitizedOutcomesForScopedReaders() throws Exception {
        Fixture fixture = provision();
        var run = execution.startRun(fixture.developer());
        PolicyDecision decision = policies.evaluate(fixture.developer(), "read_status", Map.of("verbose", true));
        assertThat(decision.effect()).isEqualTo(Effect.ALLOW);
        UUID action = UUID.randomUUID();
        ledger.authorization(fixture.developer(), action, "read_status", decision);
        ledger.intent(fixture.developer(), action, "read_status", Map.of("verbose", true),
                run.id().toString(), null, decision);
        CallToolResult raw = CallToolResult.builder()
                .addContent(TextContent.builder("Contact alice@example.com").build())
                .structuredContent(Map.of("apiKey", "plain-secret", "status", "ready"))
                .build();
        ledger.outcome(fixture.developer(), action, Outcome.COMPLETED, raw, null, 12);
        UUID failed = UUID.randomUUID();
        ledger.outcome(fixture.developer(), failed, Outcome.FAILED, null, "DOWNSTREAM_ERROR", 3);
        UUID uncertain = UUID.randomUUID();
        ledger.outcome(fixture.developer(), uncertain, Outcome.UNCERTAIN, null, "DOWNSTREAM_CALL_FAILED", 4);

        assertThat(ledger.verify(fixture.reviewer()).valid()).isTrue();
        LedgerService.Snapshot snapshot = ledger.snapshot(fixture.reviewer(), 0, 100);
        assertThat(snapshot.headSequence()).isEqualTo(6);
        assertThat(snapshot.events()).hasSize(6);
        assertThat(snapshot.events().get(2).eventJson()).contains("TOOL_INTENT");
        List<LedgerService.Event> events = ledger.events(fixture.reviewer(), 0, 100);
        assertThat(events).hasSize(6);
        assertThat(events.stream().map(event -> event.payload().get("type").asText()).toList())
                .containsExactly("RUN_STARTED", "AUTHORIZATION", "TOOL_INTENT", "TOOL_OUTCOME",
                        "TOOL_OUTCOME", "TOOL_OUTCOME");
        assertThat(events.get(2).payload().get("details").get("argumentsSha256").asText()).hasSize(64);
        assertThat(events.get(3).payload().get("details").get("status").asText()).isEqualTo("COMPLETED");
        assertThat(events.get(4).payload().get("details").get("status").asText()).isEqualTo("FAILED");
        assertThat(events.get(5).payload().get("details").get("status").asText()).isEqualTo("UNCERTAIN");
        String persisted = String.join("", jdbc.queryForList("""
                SELECT event_json FROM aegistrace.ledger_event
                WHERE tenant_id = ? AND workspace_id = ? ORDER BY sequence
                """, String.class, fixture.developer().tenantId(), fixture.developer().workspaceId()));
        assertThat(persisted).contains("[REDACTED:EMAIL:", "[REDACTED:CREDENTIAL]")
                .doesNotContain("alice@example.com", "plain-secret");
        mvc.perform(get("/api/v1/ledger/verify").header("Authorization", bearer(fixture.reviewerToken())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(true));
        mvc.perform(get("/api/v1/ledger/events").header("Authorization", bearer(fixture.auditorToken())))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].payload.type").value("RUN_STARTED"));
        mvc.perform(get("/api/v1/ledger/events").header("Authorization", bearer(fixture.developerToken())))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/replays").header("Authorization", bearer(fixture.developerToken()))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/replays").header("Authorization", bearer(fixture.reviewerToken()))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isServiceUnavailable());
        Fixture foreign = provision();
        assertThat(ledger.events(foreign.reviewer(), 0, 100)).isEmpty();
    }

    @Test
    void detectsEditedLinkedAndMissingEvents() throws Exception {
        Fixture fixture = provision();
        ledger.authorization(fixture.admin(), UUID.randomUUID(), "read_status", decision());
        ledger.authorization(fixture.admin(), UUID.randomUUID(), "read_status", decision());
        assertThat(ledger.verify(fixture.admin()).valid()).isTrue();
        String original = jdbc.queryForObject("""
                SELECT event_json FROM aegistrace.ledger_event
                WHERE tenant_id = ? AND workspace_id = ? AND sequence = 1
                """, String.class, fixture.admin().tenantId(), fixture.admin().workspaceId());
        jdbc.update("""
                UPDATE aegistrace.ledger_event SET event_json = ?
                WHERE tenant_id = ? AND workspace_id = ? AND sequence = 1
                """, original + " ", fixture.admin().tenantId(), fixture.admin().workspaceId());
        assertThat(ledger.verify(fixture.admin()).valid()).isFalse();
        assertThatThrownBy(() -> ledger.snapshot(fixture.admin(), 0, 100))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        jdbc.update("""
                UPDATE aegistrace.ledger_event SET event_json = ?
                WHERE tenant_id = ? AND workspace_id = ? AND sequence = 1
                """, original, fixture.admin().tenantId(), fixture.admin().workspaceId());
        assertThat(ledger.verify(fixture.admin()).valid()).isTrue();
        jdbc.update("""
                UPDATE aegistrace.ledger_event SET previous_hash = ?
                WHERE tenant_id = ? AND workspace_id = ? AND sequence = 2
                """, "f".repeat(64), fixture.admin().tenantId(), fixture.admin().workspaceId());
        assertThat(ledger.verify(fixture.admin()).reason()).isEqualTo("ORDER_OR_LINK_MISMATCH");
        jdbc.update("""
                DELETE FROM aegistrace.ledger_event
                WHERE tenant_id = ? AND workspace_id = ? AND sequence = 2
                """, fixture.admin().tenantId(), fixture.admin().workspaceId());
        assertThat(ledger.verify(fixture.admin()).reason()).isEqualTo("HEAD_MISMATCH");
    }

    @Test
    void concurrentAppendsKeepContinuousHashChain() throws Exception {
        Fixture fixture = provision();
        try (var workers = Executors.newFixedThreadPool(6)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int index = 0; index < 16; index++) {
                futures.add(workers.submit(() -> ledger.authorization(fixture.admin(), UUID.randomUUID(),
                        "read_status", decision())));
            }
            for (Future<?> future : futures) future.get();
        }
        assertThat(ledger.verify(fixture.admin()).valid()).isTrue();
        assertThat(ledger.verify(fixture.admin()).checkedEvents()).isEqualTo(16);
        assertThat(ledger.events(fixture.admin(), 0, 100).stream().map(LedgerService.Event::sequence).toList())
                .containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(1, 16).boxed().toList());
    }

    @Test
    void unfinishedIntentIsReportedAsUncertainWithoutBreakingIntegrity() throws Exception {
        Fixture fixture = provision();
        UUID action = UUID.randomUUID();
        ledger.authorization(fixture.admin(), action, "read_status", decision());
        ledger.intent(fixture.admin(), action, "read_status", Map.of(), null, null, decision());
        assertThat(ledger.verify(fixture.admin()).valid()).isTrue();
        assertThat(ledger.verify(fixture.admin()).unresolvedIntents()).isEqualTo(1);
        ledger.outcome(fixture.admin(), action, Outcome.UNCERTAIN, null, "DOWNSTREAM_CALL_FAILED", 7);
        assertThat(ledger.verify(fixture.admin()).unresolvedIntents()).isZero();
    }

    @Test
    void sanitizesToolNamesBeforePersistence() throws Exception {
        Fixture fixture = provision();
        UUID action = UUID.randomUUID();
        ledger.authorization(fixture.admin(), action, "lookup_alice@example.com", decision());
        ledger.intent(fixture.admin(), action, "lookup_alice@example.com", Map.of(),
                null, null, decision());
        String persisted = String.join("", jdbc.queryForList("""
                SELECT event_json FROM aegistrace.ledger_event
                WHERE tenant_id = ? AND workspace_id = ?
                """, String.class, fixture.admin().tenantId(), fixture.admin().workspaceId()));
        assertThat(persisted).contains("[REDACTED:EMAIL:").doesNotContain("alice@example.com");
        assertThat(ledger.verify(fixture.admin()).valid()).isTrue();
    }

    private Fixture provision() throws Exception {
        JsonNode tenant = json.readTree(mvc.perform(post("/api/v1/tenants")
                        .header("Authorization", bearer(BOOTSTRAP)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("slug", "ledger-" + UUID.randomUUID(),
                                "name", "Ledger", "adminName", "owner"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        UUID tenantId = UUID.fromString(tenant.get("tenantId").asText());
        UUID workspaceId = UUID.fromString(tenant.get("workspaceId").asText());
        String adminToken = tenant.get("token").asText();
        AuthenticatedActor admin = actor(tenantId, workspaceId, tenant, "ADMINISTRATOR");
        JsonNode developer = member(adminToken, workspaceId, "developer", "DEVELOPER");
        JsonNode reviewer = member(adminToken, workspaceId, "reviewer", "SECURITY_REVIEWER");
        JsonNode auditor = member(adminToken, workspaceId, "auditor", "AUDITOR");
        policies.publish(admin, workspaceId, """
                schemaVersion: 1
                rules:
                  - id: allow-status
                    priority: 10
                    effect: ALLOW
                    tools: [read_status]
                    roles: [DEVELOPER]
                """);
        return new Fixture(admin, actor(tenantId, workspaceId, developer, "DEVELOPER"),
                actor(tenantId, workspaceId, reviewer, "SECURITY_REVIEWER"),
                developer.get("token").asText(), reviewer.get("token").asText(), auditor.get("token").asText());
    }

    private JsonNode member(String adminToken, UUID workspaceId, String name, String role) throws Exception {
        return json.readTree(mvc.perform(post("/api/v1/memberships")
                        .header("Authorization", bearer(adminToken)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("workspaceId", workspaceId, "name", name,
                                "kind", "USER", "role", role))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private static PolicyDecision decision() {
        return new PolicyDecision(Effect.ALLOW, 1, "allow-status", "Allowed", null);
    }

    private static AuthenticatedActor actor(UUID tenantId, UUID workspaceId, JsonNode row, String role) {
        return new AuthenticatedActor(tenantId, workspaceId, UUID.fromString(row.get("principalId").asText()),
                null, role, "USER", false);
    }

    private static String bearer(String token) { return "Bearer " + token; }

    private record Fixture(AuthenticatedActor admin, AuthenticatedActor developer, AuthenticatedActor reviewer,
                           String developerToken, String reviewerToken, String auditorToken) { }
}
