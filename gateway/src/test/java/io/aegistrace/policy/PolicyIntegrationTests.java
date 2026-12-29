package io.aegistrace.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.aegistrace.identity.AuthenticatedActor;
import io.aegistrace.policy.PolicyDefinition.Effect;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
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
class PolicyIntegrationTests {

    private static final String BOOTSTRAP = "test-bootstrap-token-at-least-32-characters";
    private static final String ALLOW = """
            schemaVersion: 1
            rules:
              - id: allow-status
                priority: 10
                effect: ALLOW
                tools: [read_status]
                roles: [DEVELOPER]
                argumentEquals: {verbose: true}
              - id: deny-agents
                priority: 10
                effect: DENY
                tools: [read_status]
                agents: [%s]
            """;

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.7-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("aegistrace.bootstrap-token", () -> BOOTSTRAP);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PolicyService policies;
    @Autowired JdbcTemplate jdbc;

    @Test
    void versionsAndDecisionsAreScopedImmutableAndDeterministic() throws Exception {
        JsonNode tenant = json.readTree(mvc.perform(post("/api/v1/tenants")
                        .header("Authorization", "Bearer " + BOOTSTRAP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"slug\":\"policy-test\",\"name\":\"Policy\",\"adminName\":\"owner\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        UUID tenantId = UUID.fromString(tenant.get("tenantId").asText());
        UUID workspaceId = UUID.fromString(tenant.get("workspaceId").asText());
        String adminToken = tenant.get("token").asText();
        UUID agentId = UUID.randomUUID();
        AuthenticatedActor developer = new AuthenticatedActor(tenantId, workspaceId, UUID.randomUUID(), null,
                "DEVELOPER", "USER", false);
        AuthenticatedActor agent = new AuthenticatedActor(tenantId, workspaceId, agentId, null,
                "DEVELOPER", "AGENT", false);

        assertThat(policies.evaluate(developer, "read_status", Map.of("verbose", true)).effect()).isEqualTo(Effect.DENY);
        assertThat(policies.evaluate(developer, "read_status", Map.of("verbose", true)).reason())
                .isEqualTo("No active policy");

        String source = ALLOW.formatted(agentId);
        mvc.perform(post("/api/v1/policies/validate").header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("sourceYaml", source))))
                .andExpect(status().isOk());
        publish(adminToken, workspaceId, source, 1);

        assertThat(policies.evaluate(developer, "read_status", Map.of("verbose", true)).effect()).isEqualTo(Effect.ALLOW);
        assertThat(policies.evaluate(developer, "read_status", Map.of("verbose", false)).effect()).isEqualTo(Effect.DENY);
        assertThat(policies.evaluate(agent, "read_status", Map.of("verbose", true)).ruleId()).isEqualTo("deny-agents");
        assertThat(policies.evaluate(developer, "other_tool", Map.of()).effect()).isEqualTo(Effect.DENY);
        assertThat(policies.test("""
                schemaVersion: 1
                rules:
                  - id: lower-deny
                    priority: 1
                    effect: DENY
                    tools: [read_status]
                  - id: higher-allow
                    priority: 2
                    effect: ALLOW
                    tools: [read_status]
                """, developer, "read_status", Map.of()).ruleId()).isEqualTo("higher-allow");
        assertThat(policies.test("""
                schemaVersion: 1
                rules:
                  - id: approve
                    effect: REQUIRE_APPROVAL
                    tools: [read_status]
                """, developer, "read_status", Map.of()).permitsExecution()).isFalse();
        assertThat(policies.test("""
                schemaVersion: 1
                rules:
                  - id: budget
                    effect: ALLOW
                    tools: [read_status]
                    maxCallsPerRun: 3
                """, developer, "read_status", Map.of()).reason())
                .isEqualTo("Run budget enforcement is not available");

        JsonNode simulated = json.readTree(mvc.perform(post("/api/v1/policies/test")
                        .header("Authorization", "Bearer " + adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("workspaceId", workspaceId, "toolName", "read_status",
                                "role", "DEVELOPER", "arguments", Map.of("verbose", true)))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(simulated.get("effect").asText()).isEqualTo("ALLOW");
        assertThat(simulated.get("version").asInt()).isEqualTo(1);

        String deny = """
                schemaVersion: 1
                rules:
                  - id: block
                    priority: 20
                    effect: DENY
                    tools: [read_status]
                """;
        publish(adminToken, workspaceId, deny, 2);
        assertThat(policies.evaluate(developer, "read_status", Map.of("verbose", true)).ruleId()).isEqualTo("block");
        mvc.perform(get("/api/v1/policies/workspaces/{id}/versions", workspaceId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE aegistrace.policy_version SET source_yaml = ?
                WHERE tenant_id = ? AND workspace_id = ? AND version = 1
                """, deny, tenantId, workspaceId)).isInstanceOf(DataAccessException.class);

        mvc.perform(post("/api/v1/policies/workspaces/{id}/activate/1", workspaceId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNoContent());
        assertThat(policies.evaluate(developer, "read_status", Map.of("verbose", true)).version()).isEqualTo(1);
        assertThat(policies.source(tenantId, workspaceId, 2)).isEqualTo(deny);
        mvc.perform(post("/api/v1/policies/workspaces/{id}/versions", UUID.randomUUID())
                        .header("Authorization", "Bearer " + adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("sourceYaml", deny))))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsMalformedAndUnsupportedRules() {
        assertThatThrownBy(() -> policies.validate("schemaVersion: 1\nrules: []\nunknown: true"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policies.validate("""
                schemaVersion: 1
                rules:
                  - id: duplicate
                    effect: ALLOW
                    tools: [read_status]
                  - id: duplicate
                    effect: DENY
                    tools: [read_status]
                """)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policies.validate("""
                schemaVersion: 1
                rules:
                  - id: unsupported
                    effect: ALLOW
                    tools: [read_status]
                    maxCallsPerRun: 0
                """)).isInstanceOf(IllegalArgumentException.class);
    }

    private void publish(String token, UUID workspaceId, String source, int version) throws Exception {
        JsonNode response = json.readTree(mvc.perform(post("/api/v1/policies/workspaces/{id}/versions", workspaceId)
                        .header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("sourceYaml", source))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        assertThat(response.get("version").asInt()).isEqualTo(version);
    }
}
