package io.aegistrace.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.aegistrace.identity.AuthenticatedActor;
import io.aegistrace.policy.PolicyDecision;
import io.aegistrace.policy.PolicyDefinition.Effect;
import io.aegistrace.policy.PolicyService;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ApprovalIntegrationTests {

    private static final String BOOTSTRAP = "test-bootstrap-token-at-least-32-characters";
    private static final String RULE = """
            schemaVersion: 1
            rules:
              - id: approve-action
                priority: 10
                effect: REQUIRE_APPROVAL
                tools: [read_status]
                roles: [DEVELOPER]
            """;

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
    @Autowired ApprovalService approvals;
    @Autowired PolicyService policies;

    @Test
    void approvalsRequireAnIndependentScopedReviewerAndExactOneTimeRetry() throws Exception {
        Fixture fixture = provision();
        PolicyDecision decision = policies.evaluate(fixture.developer(), "read_status", Map.of("verbose", true));
        assertThat(decision.effect()).isEqualTo(Effect.REQUIRE_APPROVAL);
        UUID run = UUID.randomUUID();
        var pending = approvals.request(fixture.developer(), "read_status", Map.of("verbose", true),
                run.toString(), decision);
        Fixture foreign = provision();
        assertThat(pending.status()).isEqualTo("PENDING");
        assertThat(pending.arguments()).isEqualTo(Map.of("verbose", true));
        assertThatThrownBy(() -> approvals.get(foreign.reviewer(), pending.id()))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> approvals.decide(foreign.reviewer(), pending.id(),
                ApprovalService.Decision.APPROVE)).isInstanceOf(ResponseStatusException.class);
        mvc.perform(get("/api/v1/approvals/{id}", pending.id()).header("Authorization", bearer(fixture.otherToken())))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/approvals/{id}/decisions", pending.id())
                        .header("Authorization", bearer(fixture.developerToken()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"APPROVE\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/approvals/{id}/decisions", pending.id())
                        .header("Authorization", bearer(fixture.reviewerToken()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"APPROVE\"}"))
                .andExpect(status().isOk());
        assertThatThrownBy(() -> approvals.consume(fixture.developer(), pending.id(), "read_status",
                Map.of("verbose", false), run.toString(), decision)).isInstanceOf(ApprovalService.Rejected.class);
        assertThatThrownBy(() -> approvals.consume(fixture.developer(), pending.id(), "other_tool",
                Map.of("verbose", true), run.toString(), decision)).isInstanceOf(ApprovalService.Rejected.class);
        assertThatThrownBy(() -> approvals.consume(fixture.developer(), pending.id(), "read_status",
                Map.of("verbose", true), UUID.randomUUID().toString(), decision))
                .isInstanceOf(ApprovalService.Rejected.class);
        assertThatThrownBy(() -> approvals.consume(fixture.other(), pending.id(), "read_status",
                Map.of("verbose", true), run.toString(), decision)).isInstanceOf(ApprovalService.Rejected.class);
        assertThatThrownBy(() -> approvals.consume(fixture.developer(), pending.id(), "read_status",
                Map.of("verbose", true), run.toString(), new PolicyDecision(Effect.REQUIRE_APPROVAL,
                        decision.version() + 1, decision.ruleId(), "approval", null)))
                .isInstanceOf(ApprovalService.Rejected.class);
        approvals.consume(fixture.developer(), pending.id(), "read_status", Map.of("verbose", true),
                run.toString(), decision);
        assertThat(approvals.get(fixture.developer(), pending.id()).status()).isEqualTo("CONSUMED");
        assertThatThrownBy(() -> approvals.consume(fixture.developer(), pending.id(), "read_status",
                Map.of("verbose", true), run.toString(), decision)).isInstanceOf(ApprovalService.Rejected.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM aegistrace.approval_request WHERE id = ? AND "
                + "status = 'CONSUMED'", Integer.class, pending.id())).isEqualTo(1);
    }

    @Test
    void rejectionExpiryAndPolicyChangeFailClosed() throws Exception {
        Fixture fixture = provision();
        PolicyDecision decision = policies.evaluate(fixture.developer(), "read_status", Map.of());
        var rejected = approvals.request(fixture.developer(), "read_status", Map.of(), null, decision);
        approvals.decide(fixture.reviewer(), rejected.id(), ApprovalService.Decision.REJECT);
        assertThatThrownBy(() -> approvals.consume(fixture.developer(), rejected.id(), "read_status",
                Map.of(), null, decision)).isInstanceOf(ApprovalService.Rejected.class);
        var expired = approvals.request(fixture.developer(), "read_status", Map.of(), null, decision);
        jdbc.update("UPDATE aegistrace.approval_request SET expires_at = clock_timestamp() - interval '1 second' "
                + "WHERE id = ?", expired.id());
        assertThat(approvals.get(fixture.developer(), expired.id()).status()).isEqualTo("EXPIRED");
        assertThatThrownBy(() -> approvals.decide(fixture.reviewer(), expired.id(), ApprovalService.Decision.APPROVE))
                .isInstanceOf(ResponseStatusException.class);
        var approved = approvals.request(fixture.developer(), "read_status", Map.of(), null, decision);
        approvals.decide(fixture.reviewer(), approved.id(), ApprovalService.Decision.APPROVE);
        jdbc.update("UPDATE aegistrace.approval_request SET expires_at = clock_timestamp() - interval '1 second' "
                + "WHERE id = ?", approved.id());
        assertThatThrownBy(() -> approvals.consume(fixture.developer(), approved.id(), "read_status",
                Map.of(), null, decision)).isInstanceOf(ApprovalService.Rejected.class);
        assertThat(approvals.get(fixture.developer(), approved.id()).status()).isEqualTo("EXPIRED");
        var stale = approvals.request(fixture.developer(), "read_status", Map.of(), null, decision);
        var staleApproved = approvals.request(fixture.developer(), "read_status", Map.of(), null, decision);
        approvals.decide(fixture.reviewer(), staleApproved.id(), ApprovalService.Decision.APPROVE);
        policies.publish(fixture.admin(), fixture.admin().workspaceId(), RULE);
        assertThatThrownBy(() -> approvals.consume(fixture.developer(), staleApproved.id(), "read_status",
                Map.of(), null, decision)).isInstanceOf(ApprovalService.Rejected.class);
        assertThatThrownBy(() -> approvals.decide(fixture.reviewer(), stale.id(), ApprovalService.Decision.APPROVE))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> approvals.decide(fixture.admin(), stale.id(), ApprovalService.Decision.APPROVE))
                .isInstanceOf(ResponseStatusException.class);
        var self = approvals.request(fixture.admin(), "read_status", Map.of(), null,
                new PolicyDecision(Effect.REQUIRE_APPROVAL, 2, "approve-action", "approval", null));
        assertThatThrownBy(() -> approvals.decide(fixture.admin(), self.id(), ApprovalService.Decision.APPROVE))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void concurrentRetriesCanConsumeApprovalOnlyOnce() throws Exception {
        Fixture fixture = provision();
        PolicyDecision decision = policies.evaluate(fixture.developer(), "read_status", Map.of());
        var pending = approvals.request(fixture.developer(), "read_status", Map.of(), null, decision);
        approvals.decide(fixture.reviewer(), pending.id(), ApprovalService.Decision.APPROVE);
        CountDownLatch start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Boolean> retry = () -> {
                start.await();
                try {
                    approvals.consume(fixture.developer(), pending.id(), "read_status", Map.of(), null, decision);
                    return true;
                } catch (ApprovalService.Rejected rejected) {
                    return false;
                }
            };
            Future<Boolean> first = workers.submit(retry);
            Future<Boolean> second = workers.submit(retry);
            start.countDown();
            assertThat((first.get() ? 1 : 0) + (second.get() ? 1 : 0)).isEqualTo(1);
        }
    }

    private Fixture provision() throws Exception {
        JsonNode tenant = json.readTree(mvc.perform(post("/api/v1/tenants")
                        .header("Authorization", bearer(BOOTSTRAP)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("slug", "approval-" + UUID.randomUUID(),
                                "name", "Approval", "adminName", "owner"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        UUID tenantId = UUID.fromString(tenant.get("tenantId").asText());
        UUID workspaceId = UUID.fromString(tenant.get("workspaceId").asText());
        String adminToken = tenant.get("token").asText();
        AuthenticatedActor admin = actor(tenantId, workspaceId, tenant, "ADMINISTRATOR");
        JsonNode developer = member(adminToken, workspaceId, "developer", "DEVELOPER");
        JsonNode reviewer = member(adminToken, workspaceId, "reviewer", "SECURITY_REVIEWER");
        JsonNode other = member(adminToken, workspaceId, "other", "DEVELOPER");
        policies.publish(admin, workspaceId, RULE);
        return new Fixture(admin, actor(tenantId, workspaceId, developer, "DEVELOPER"),
                actor(tenantId, workspaceId, reviewer, "SECURITY_REVIEWER"),
                actor(tenantId, workspaceId, other, "DEVELOPER"), developer.get("token").asText(),
                reviewer.get("token").asText(), other.get("token").asText());
    }

    private JsonNode member(String adminToken, UUID workspaceId, String name, String role) throws Exception {
        return json.readTree(mvc.perform(post("/api/v1/memberships")
                        .header("Authorization", bearer(adminToken)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("workspaceId", workspaceId, "name", name,
                                "kind", "USER", "role", role))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private static AuthenticatedActor actor(UUID tenantId, UUID workspaceId, JsonNode row, String role) {
        return new AuthenticatedActor(tenantId, workspaceId, UUID.fromString(row.get("principalId").asText()),
                null, role, "USER", false);
    }

    private static String bearer(String token) { return "Bearer " + token; }

    private record Fixture(AuthenticatedActor admin, AuthenticatedActor developer, AuthenticatedActor reviewer,
                           AuthenticatedActor other, String developerToken, String reviewerToken, String otherToken) { }
}
