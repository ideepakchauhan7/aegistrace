package io.aegistrace.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.aegistrace.mcp.WorkspaceDownstreamService;
import io.modelcontextprotocol.modern.client.McpSyncClient;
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
class IdentityIntegrationTests {

    private static final String BOOTSTRAP = "test-bootstrap-token-at-least-32-characters";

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
    @Autowired WorkspaceDownstreamService downstream;
    @Autowired CredentialService credentials;
    @Autowired McpSyncClient defaultClient;

    @Test
    void credentialsAreTenantScopedAndRevocable() throws Exception {
        mvc.perform(post("/mcp").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());

        JsonNode first = provision("acme");
        JsonNode second = provision("other");
        String admin = first.get("token").asText();
        String otherAdmin = second.get("token").asText();
        String otherWorkspace = second.get("workspaceId").asText();

        mvc.perform(put("/api/v1/mcp/downstream").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"http://localhost:9999/mcp\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/mcp/downstream").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.url")
                        .value("http://localhost:9999/mcp"));
        mvc.perform(get("/api/v1/mcp/downstream").header("Authorization", "Bearer " + otherAdmin))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.url")
                        .value("http://localhost:8081/mcp"));
        assertThat(downstream.clientFor(credentials.authenticate(admin))).isNotSameAs(defaultClient);
        assertThat(downstream.clientFor(credentials.authenticate(otherAdmin))).isSameAs(defaultClient);
        mvc.perform(put("/api/v1/mcp/downstream").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"http://169.254.169.254/latest/meta-data\"}"))
                .andExpect(status().isBadRequest());

        String workspaceList = mvc.perform(get("/api/v1/workspaces").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(workspaceList).contains(first.get("workspaceId").asText()).doesNotContain(otherWorkspace);

        mvc.perform(post("/api/v1/memberships").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceId\":\"" + otherWorkspace
                                + "\",\"name\":\"foreign\",\"kind\":\"AGENT\",\"role\":\"DEVELOPER\"}"))
                .andExpect(status().isNotFound());

        JsonNode member = json.readTree(mvc.perform(post("/api/v1/memberships")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceId\":\"" + first.get("workspaceId").asText()
                                + "\",\"name\":\"reader\",\"kind\":\"USER\",\"role\":\"AUDITOR\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String auditor = member.get("token").asText();
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + auditor))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/workspaces").header("Authorization", "Bearer " + auditor))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/tenants").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"slug\":\"third\",\"name\":\"Third\",\"adminName\":\"root\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(delete("/api/v1/credentials/" + member.get("credentialId").asText())
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + auditor))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void additionalMcpServersAreTenantScopedAndAdministratorManaged() throws Exception {
        JsonNode first = provision("servers-first");
        JsonNode second = provision("servers-second");
        String admin = first.get("token").asText();
        String otherAdmin = second.get("token").asText();
        mvc.perform(post("/api/v1/mcp/servers").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"github\",\"url\":\"http://localhost:9998/mcp\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/v1/mcp/servers").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].name")
                        .value("github"));
        mvc.perform(get("/api/v1/mcp/servers").header("Authorization", "Bearer " + otherAdmin))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$").isEmpty());
        mvc.perform(post("/api/v1/mcp/servers").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"metadata\",\"url\":\"http://169.254.169.254/latest\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(delete("/api/v1/mcp/servers/github").header("Authorization", "Bearer " + admin))
                .andExpect(status().isNoContent());
    }

    private JsonNode provision(String slug) throws Exception {
        String body = mvc.perform(post("/api/v1/tenants")
                        .header("Authorization", "Bearer " + BOOTSTRAP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"slug\":\"" + slug + "\",\"name\":\"" + slug
                                + "\",\"adminName\":\"owner\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }
}
