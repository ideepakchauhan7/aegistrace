package io.aegistrace.mcp;

import io.aegistrace.identity.AuthenticatedActor;
import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WorkspaceDownstreamService {
    private final JdbcTemplate jdbc;
    private final McpProxyProperties properties;
    private final McpSyncClient defaultClient;
    private final Map<String, McpSyncClient> clients = new ConcurrentHashMap<>();

    public WorkspaceDownstreamService(JdbcTemplate jdbc, McpProxyProperties properties,
                                      McpSyncClient defaultClient) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.defaultClient = defaultClient;
    }

    public String endpoint(AuthenticatedActor actor) {
        return jdbc.query("""
                SELECT endpoint_url FROM aegistrace.workspace_downstream
                WHERE tenant_id = ? AND workspace_id = ?
                """, result -> result.next() ? result.getString(1) : properties.downstream().url(),
                actor.tenantId(), actor.workspaceId());
    }

    @Transactional
    public String configure(AuthenticatedActor actor, String url) {
        if (!"ADMINISTRATOR".equals(actor.role())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Workspace administrator required");
        }
        URI endpoint = validate(url);
        jdbc.update("""
                INSERT INTO aegistrace.workspace_downstream (tenant_id, workspace_id, endpoint_url)
                VALUES (?, ?, ?)
                ON CONFLICT (tenant_id, workspace_id)
                DO UPDATE SET endpoint_url = EXCLUDED.endpoint_url, updated_at = now()
                """, actor.tenantId(), actor.workspaceId(), endpoint.toString());
        return endpoint.toString();
    }

    public java.util.List<ServerEndpoint> servers(AuthenticatedActor actor) {
        return jdbc.query("""
                SELECT name, endpoint_url FROM aegistrace.workspace_mcp_server
                WHERE tenant_id = ? AND workspace_id = ? ORDER BY name
                """, (row, index) -> new ServerEndpoint(row.getString(1), row.getString(2)),
                actor.tenantId(), actor.workspaceId());
    }

    @Transactional
    public ServerEndpoint register(AuthenticatedActor actor, String name, String url) {
        requireAdministrator(actor);
        if (name == null || !name.matches("[a-z0-9][a-z0-9-]{0,39}") || "default".equals(name)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid MCP server name");
        }
        String endpoint = validate(url).toString();
        jdbc.update("""
                INSERT INTO aegistrace.workspace_mcp_server
                    (tenant_id, workspace_id, name, endpoint_url)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (tenant_id, workspace_id, name)
                DO UPDATE SET endpoint_url = EXCLUDED.endpoint_url, updated_at = now()
                """, actor.tenantId(), actor.workspaceId(), name, endpoint);
        return new ServerEndpoint(name, endpoint);
    }

    @Transactional
    public void remove(AuthenticatedActor actor, String name) {
        requireAdministrator(actor);
        if (jdbc.update("""
                DELETE FROM aegistrace.workspace_mcp_server
                WHERE tenant_id = ? AND workspace_id = ? AND name = ?
                """, actor.tenantId(), actor.workspaceId(), name) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "MCP server not found");
        }
    }

    public Map<String, McpSyncClient> namedClients(AuthenticatedActor actor) {
        Map<String, McpSyncClient> result = new java.util.LinkedHashMap<>();
        for (ServerEndpoint server : servers(actor)) {
            result.put(server.name(), clients.computeIfAbsent(server.url(), this::newClient));
        }
        return result;
    }

    private static void requireAdministrator(AuthenticatedActor actor) {
        if (!"ADMINISTRATOR".equals(actor.role())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Workspace administrator required");
        }
    }

    public record ServerEndpoint(String name, String url) { }

    public McpSyncClient clientFor(AuthenticatedActor actor) {
        String url = endpoint(actor);
        if (url.equals(properties.downstream().url())) {
            return defaultClient;
        }
        return clients.computeIfAbsent(url, this::newClient);
    }

    private URI validate(String url) {
        if (url == null || url.length() > 2048) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid MCP endpoint URL");
        }
        try {
            URI uri = URI.create(url);
            if (!("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
                    || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null
                    || uri.getPath() == null || uri.getPath().isBlank()
                    || properties.downstream().allowedHosts().stream()
                    .noneMatch(host -> host.equalsIgnoreCase(uri.getHost()))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "MCP endpoint host is not allowlisted");
            }
            return uri;
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid MCP endpoint URL");
        }
    }

    private McpSyncClient newClient(String url) {
        var transport = HttpClientMcpTransport.builder(url)
                .connectTimeout(properties.downstream().connectTimeout())
                .maxResponseSize(properties.downstream().maxRequestBytes())
                .build();
        return McpClient.sync(transport)
                .clientInfo(Implementation.builder("aegistrace-gateway", "0.1.0").build())
                .roundTimeout(properties.downstream().requestTimeout())
                .callTimeout(properties.downstream().requestTimeout())
                .build();
    }
}
