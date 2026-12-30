package io.aegistrace.identity;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class EdgeTokenIntegrationTests {
    private static final String EDGE = "test-edge-token-at-least-32-characters";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.7-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("aegistrace.bootstrap-token", () -> "test-bootstrap-token-at-least-32-characters");
        registry.add("aegistrace.edge-token", () -> EDGE);
    }

    @Autowired MockMvc mvc;

    @Test
    void onlyEdgeRequestsReachPublicApi() throws Exception {
        mvc.perform(get("/api/v1/status")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/status").header("X-AegisTrace-Edge-Token", "wrong"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/status").header("X-AegisTrace-Edge-Token", EDGE))
                .andExpect(status().isOk());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
