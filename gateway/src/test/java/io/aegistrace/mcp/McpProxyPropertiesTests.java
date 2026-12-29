package io.aegistrace.mcp;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.Test;

class McpProxyPropertiesTests {

    @Test
    void rejectsDownstreamHostOutsideExplicitAllowlist() {
        assertThatIllegalArgumentException().isThrownBy(() -> new McpProxyProperties(
                new McpProxyProperties.Downstream("http://127.0.0.1:8081/mcp", Set.of("localhost"), null,
                        Duration.ofSeconds(3), Duration.ofSeconds(10), 1_048_576),
                new McpProxyProperties.Server(Set.of("localhost"))));
    }

    @Test
    void rejectsCredentialsInDownstreamUrl() {
        assertThatIllegalArgumentException().isThrownBy(() -> new McpProxyProperties(
                new McpProxyProperties.Downstream("http://user:password@localhost:8081/mcp", Set.of("localhost"), null,
                        Duration.ofSeconds(3), Duration.ofSeconds(10), 1_048_576),
                new McpProxyProperties.Server(Set.of("localhost"))));
    }
}
