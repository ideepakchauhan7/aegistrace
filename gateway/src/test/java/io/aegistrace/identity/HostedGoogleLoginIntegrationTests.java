package io.aegistrace.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.web.http.SessionRepositoryFilter;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class HostedGoogleLoginIntegrationTests {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.7-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("aegistrace.bootstrap-token", () -> "test-bootstrap-token-at-least-32-characters");
        registry.add("aegistrace.login.google.enabled", () -> "true");
        registry.add("AEGISTRACE_PUBLIC_URL", () -> "https://example.test");
        registry.add("AEGISTRACE_GOOGLE_CLIENT_ID", () -> "test-client-id");
        registry.add("AEGISTRACE_GOOGLE_CLIENT_SECRET", () -> "test-client-secret");
    }

    MockMvc mvc;
    @Autowired WebApplicationContext context;
    @Autowired SessionRepositoryFilter<?> sessionFilter;
    @Autowired FilterChainProxy securityFilter;
    @Autowired ObjectMapper json;
    @Autowired HostedGoogleAccountService accounts;
    @Autowired CredentialService credentials;
    @Autowired SessionRepository<?> sessions;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(sessionFilter, securityFilter).build();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private Cookie browserSession(UUID accountId) {
        SessionRepository repository = sessions;
        Session session = (Session) repository.createSession();
        session.setAttribute(HostedGoogleAccountService.SESSION_ACCOUNT_ID, accountId);
        repository.save(session);
        return new Cookie("AEGISTRACE_SESSION", Base64.getEncoder()
                .encodeToString(session.getId().getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void googleIdentityGetsPrivateWorkspaceAndCanIssueAgentCredential() throws Exception {
        var first = accounts.findOrCreate("google-subject-one", "one@example.test", "One");
        var repeated = accounts.findOrCreate("google-subject-one", "one@example.test", "One");
        var second = accounts.findOrCreate("google-subject-two", "one@example.test", "Another One");
        assertThat(repeated.id()).isEqualTo(first.id());
        assertThat(second.tenantId()).isNotEqualTo(first.tenantId());
        assertThat(second.workspaceId()).isNotEqualTo(first.workspaceId());

        var cookie = browserSession(first.id());
        var stateResponse = mvc.perform(get("/api/v1/auth/session").cookie(cookie))
                .andExpect(status().isOk()).andReturn().getResponse();
        if (stateResponse.getCookie("AEGISTRACE_SESSION") != null) cookie = stateResponse.getCookie("AEGISTRACE_SESSION");
        JsonNode state = json.readTree(stateResponse.getContentAsString());
        assertThat(state.get("authenticated").asBoolean()).isTrue();
        assertThat(state.get("workspaceId").asText()).isEqualTo(first.workspaceId().toString());
        String csrf = state.get("csrfToken").asText();
        assertThat(csrf).isNotBlank();

        var meResponse = mvc.perform(get("/api/v1/me").cookie(cookie))
                .andExpect(status().isOk()).andReturn().getResponse();
        if (meResponse.getCookie("AEGISTRACE_SESSION") != null) cookie = meResponse.getCookie("AEGISTRACE_SESSION");
        String request = "{\"workspaceId\":\"" + first.workspaceId()
                + "\",\"name\":\"my-agent\",\"kind\":\"AGENT\",\"role\":\"DEVELOPER\"}";
        var rejectedResponse = mvc.perform(post("/api/v1/memberships").cookie(cookie)
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isForbidden()).andReturn().getResponse();
        if (rejectedResponse.getCookie("AEGISTRACE_SESSION") != null) cookie = rejectedResponse.getCookie("AEGISTRACE_SESSION");
        var refreshedResponse = mvc.perform(get("/api/v1/auth/session").cookie(cookie))
                .andExpect(status().isOk()).andReturn().getResponse();
        if (refreshedResponse.getCookie("AEGISTRACE_SESSION") != null) cookie = refreshedResponse.getCookie("AEGISTRACE_SESSION");
        csrf = json.readTree(refreshedResponse.getContentAsString())
                .get("csrfToken").asText();
        JsonNode issued = json.readTree(mvc.perform(post("/api/v1/memberships").cookie(cookie)
                        .header("X-CSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        assertThat(credentials.authenticate(issued.get("token").asText()).kind()).isEqualTo("AGENT");
        assertThat(credentials.authenticate(issued.get("token").asText()).workspaceId())
                .isEqualTo(first.workspaceId());

        var otherCookie = browserSession(second.id());
        JsonNode other = json.readTree(mvc.perform(get("/api/v1/me").cookie(otherCookie))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(UUID.fromString(other.get("workspaceId").asText())).isEqualTo(second.workspaceId());

        mvc.perform(post("/api/v1/auth/logout").cookie(cookie).header("X-CSRF-TOKEN", csrf))
                .andExpect(status().isNoContent());
        JsonNode afterLogout = json.readTree(mvc.perform(get("/api/v1/auth/session").cookie(cookie))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(afterLogout.get("authenticated").asBoolean()).isFalse();
    }

    @Test
    void googleAuthorizationUsesPublicCallback() throws Exception {
        String redirect = mvc.perform(get("/oauth2/authorization/google"))
                .andExpect(status().isFound()).andReturn().getResponse().getHeader("Location");
        assertThat(redirect).contains("accounts.google.com", "https://example.test/login/oauth2/code/google");
    }
}
