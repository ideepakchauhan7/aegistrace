package io.aegistrace.mcp;

import java.net.URI;
import java.time.Duration;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

@ConfigurationProperties("aegistrace.mcp")
public record McpProxyProperties(Downstream downstream, Server server) {

    public McpProxyProperties {
        if (downstream == null || server == null) {
            throw new IllegalArgumentException("MCP downstream and server settings are required");
        }
        URI endpoint = URI.create(downstream.url());
        if (!Set.of("http", "https").contains(endpoint.getScheme()) || endpoint.getHost() == null
                || endpoint.getUserInfo() != null || endpoint.getQuery() != null || endpoint.getFragment() != null
                || !StringUtils.hasText(endpoint.getPath())) {
            throw new IllegalArgumentException("MCP downstream URL must be an HTTP(S) endpoint without credentials, query, or fragment");
        }
        if (downstream.allowedHosts() == null || downstream.allowedHosts().stream()
                .noneMatch(host -> host.equalsIgnoreCase(endpoint.getHost()))) {
            throw new IllegalArgumentException("MCP downstream host is not in MCP_DOWNSTREAM_ALLOWED_HOSTS");
        }
        if (downstream.connectTimeout() == null || downstream.connectTimeout().isNegative()
                || downstream.connectTimeout().isZero() || downstream.requestTimeout() == null
                || downstream.requestTimeout().isNegative() || downstream.requestTimeout().isZero()
                || downstream.maxRequestBytes() < 1) {
            throw new IllegalArgumentException("MCP timeouts and request size must be positive");
        }
        if (server.allowedHosts() == null || server.allowedHosts().isEmpty()) {
            throw new IllegalArgumentException("At least one MCP server allowed host is required");
        }
    }

    public record Downstream(String url, Set<String> allowedHosts, String bearerToken, Duration connectTimeout,
                             Duration requestTimeout, int maxRequestBytes) {
    }

    public record Server(Set<String> allowedHosts, Set<String> allowedOrigins) {
        public Server {
            allowedOrigins = allowedOrigins == null ? Set.of() : Set.copyOf(allowedOrigins);
        }
    }
}
