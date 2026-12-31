package io.aegistrace.mcp;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import io.modelcontextprotocol.server.transport.ServerTransportSecurityException;
import org.junit.jupiter.api.Test;

class McpProxyPropertiesTests {

    @Test
    void rejectsDownstreamHostOutsideExplicitAllowlist() {
        assertThatIllegalArgumentException().isThrownBy(() -> new McpProxyProperties(
                new McpProxyProperties.Downstream("http://127.0.0.1:8081/mcp", Set.of("localhost"), null,
                        Duration.ofSeconds(3), Duration.ofSeconds(10), 1_048_576),
                new McpProxyProperties.Server(Set.of("localhost"), Set.of())));
    }

    @Test
    void rejectsCredentialsInDownstreamUrl() {
        assertThatIllegalArgumentException().isThrownBy(() -> new McpProxyProperties(
                new McpProxyProperties.Downstream("http://user:password@localhost:8081/mcp", Set.of("localhost"), null,
                        Duration.ofSeconds(3), Duration.ofSeconds(10), 1_048_576),
                new McpProxyProperties.Server(Set.of("localhost"), Set.of())));
    }

    @Test
    @SuppressWarnings("deprecation")
    void permitsConfiguredBrowserOriginAndRejectsOtherOrigins() {
        var properties = new McpProxyProperties(
                new McpProxyProperties.Downstream("http://localhost:8081/mcp", Set.of("localhost"), null,
                        Duration.ofSeconds(3), Duration.ofSeconds(10), 1_048_576),
                new McpProxyProperties.Server(Set.of("gateway.example"), Set.of("https://demo.example")));
        var validator = McpProxyConfiguration.serverHeaderValidator(properties);
        assertThatNoException().isThrownBy(() -> validator.validateHeaders(Map.of(
                "Host", List.of("gateway.example"), "Origin", List.of("https://demo.example"))));
        assertThatThrownBy(() -> validator.validateHeaders(Map.of(
                "Host", List.of("gateway.example"), "Origin", List.of("https://other.example"))))
                .isInstanceOfSatisfying(ServerTransportSecurityException.class,
                        exception -> org.assertj.core.api.Assertions.assertThat(exception.getStatusCode()).isEqualTo(403));
    }
}
