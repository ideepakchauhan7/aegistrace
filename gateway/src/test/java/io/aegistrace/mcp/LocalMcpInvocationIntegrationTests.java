package io.aegistrace.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class LocalMcpInvocationIntegrationTests {
    private static final String BOOTSTRAP = "test-bootstrap-token-at-least-32-characters";
    private static final String POLICY = """
            schemaVersion: 1
            rules:
              - id: local-status
                priority: 10
                effect: ALLOW
                tools: [local__read_status]
                roles: [DEVELOPER]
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

    @Test
    void localCallsRequirePolicyAndRecordTheirOutcome() throws Exception {
        JsonNode tenant = request("/api/v1/tenants", BOOTSTRAP,
                Map.of("slug", "local-mcp", "name", "Local MCP", "adminName", "Owner"));
        String admin = tenant.get("token").asText();
        String workspaceId = tenant.get("workspaceId").asText();
        request("/api/v1/policies/workspaces/" + workspaceId + "/versions", admin,
                Map.of("sourceYaml", POLICY));
        JsonNode member = request("/api/v1/memberships", admin,
                Map.of("workspaceId", workspaceId, "name", "local-agent", "kind", "AGENT",
                        "role", "DEVELOPER"));
        String agent = member.get("token").asText();
        String path = "/api/v1/mcp/local/invocations";

        JsonNode denied = request(path, agent,
                Map.of("server", "local", "tool", "blocked_status", "arguments", Map.of()));
        assertThat(denied.get("allowed").asBoolean()).isFalse();
        assertThat(denied.get("code").asText()).isEqualTo("POLICY_DENIED");

        JsonNode invalidRun = request(path, agent,
                Map.of("server", "local", "tool", "read_status", "arguments", Map.of(), "runId", "bad"));
        assertThat(invalidRun.get("code").asText()).isEqualTo("EXECUTION_LIMIT");

        JsonNode allowed = request(path, agent,
                Map.of("server", "local", "tool", "read_status", "arguments", Map.of()));
        assertThat(allowed.get("allowed").asBoolean()).isTrue();
        String id = allowed.get("invocationId").asText();
        mvc.perform(post(path + "/" + id + "/complete")
                        .header("Authorization", "Bearer " + agent)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("result", Map.of("content",
                                java.util.List.of(Map.of("type", "text", "text", "tool result")))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].text").value("tool result"));
        mvc.perform(post(path + "/" + id + "/complete")
                        .header("Authorization", "Bearer " + agent)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"result\":null}"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/ledger/events").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.payload.type == 'TOOL_OUTCOME')]").isNotEmpty());
    }

    private JsonNode request(String path, String token, Object body) throws Exception {
        String response = mvc.perform(post(path).header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(status().is2xxSuccessful())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }
}
