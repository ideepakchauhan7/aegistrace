package io.aegistrace.demo;

import io.aegistrace.identity.AuthenticatedActor;
import io.aegistrace.identity.CredentialService;
import io.aegistrace.mcp.WorkspaceDownstreamService;
import io.aegistrace.policy.PolicyService;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/demo")
public class GuestDemoController {

    private static final String POLICY = """
            schemaVersion: 1
            rules:
              - id: allow-status
                priority: 10
                effect: ALLOW
                tools: [read_status, read_secret, read_injection, slow_call, fail_call, directory__lookup_contact]
                roles: [DEVELOPER]
              - id: deny-change
                priority: 10
                effect: DENY
                tools: [blocked_status]
                roles: [DEVELOPER]
              - id: approve-status
                priority: 10
                effect: REQUIRE_APPROVAL
                tools: [approval_status]
                roles: [DEVELOPER]
            """;

    private final JdbcTemplate jdbc;
    private final CredentialService credentials;
    private final PolicyService policies;
    private final WorkspaceDownstreamService downstream;
    private final boolean enabled;
    private final String demoUrl;

    public GuestDemoController(JdbcTemplate jdbc, CredentialService credentials, PolicyService policies,
                               WorkspaceDownstreamService downstream,
                               @Value("${aegistrace.demo.enabled:false}") boolean enabled,
                               @Value("${aegistrace.demo.downstream-url:}") String demoUrl) {
        this.jdbc = jdbc;
        this.credentials = credentials;
        this.policies = policies;
        this.downstream = downstream;
        this.enabled = enabled;
        this.demoUrl = demoUrl;
        if (enabled && !demoUrl.endsWith("/mcp")) {
            throw new IllegalStateException("Guest demo requires AEGISTRACE_DEMO_DOWNSTREAM_URL ending in /mcp");
        }
    }

    @PostMapping("/sessions")
    @Transactional
    public GuestSession create(HttpServletRequest request) {
        if (!enabled) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        String forwarded = request.getHeader("X-Real-IP");
        String address = forwarded != null && forwarded.matches("[0-9a-fA-F:.]{3,64}")
                ? forwarded : request.getRemoteAddr();
        String ipHash = sha256(address);
        jdbc.execute("SELECT pg_advisory_xact_lock(72616666201)");
        cleanup();
        int recent = jdbc.queryForObject("""
                SELECT count(*) FROM aegistrace.guest_session
                WHERE ip_hash = ? AND created_at > now() - interval '1 hour'
                """, Integer.class, ipHash);
        int active = jdbc.queryForObject("""
                SELECT count(*) FROM aegistrace.guest_session WHERE expires_at > now()
                """, Integer.class);
        if (recent >= 10 || active >= 100) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Guest demo capacity reached");
        }
        UUID sessionId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID developerId = UUID.randomUUID();
        UUID reviewerId = UUID.randomUUID();
        Instant expiresAt = Instant.now().plusSeconds(900);
        String slug = "guest-" + sessionId.toString().replace("-", "");
        jdbc.update("INSERT INTO aegistrace.tenant (id, slug, name) VALUES (?, ?, 'Guest demo')",
                tenantId, slug);
        jdbc.update("""
                INSERT INTO aegistrace.workspace (id, tenant_id, slug, name)
                VALUES (?, ?, 'demo', 'Isolated demo')
                """, workspaceId, tenantId);
        for (var principal : List.of(
                new Principal(adminId, "Demo admin", "ADMINISTRATOR"),
                new Principal(developerId, "Demo developer", "DEVELOPER"),
                new Principal(reviewerId, "Demo reviewer", "SECURITY_REVIEWER"))) {
            jdbc.update("INSERT INTO aegistrace.principal (id, tenant_id, name, kind) VALUES (?, ?, ?, 'USER')",
                    principal.id(), tenantId, principal.name());
            jdbc.update("""
                    INSERT INTO aegistrace.workspace_membership (tenant_id, principal_id, workspace_id, role)
                    VALUES (?, ?, ?, ?)
                    """, tenantId, principal.id(), workspaceId, principal.role());
        }
        jdbc.update("""
                INSERT INTO aegistrace.guest_session (id, tenant_id, ip_hash, expires_at)
                VALUES (?, ?, ?, ?)
                """, sessionId, tenantId, ipHash, Timestamp.from(expiresAt));
        var admin = new AuthenticatedActor(tenantId, workspaceId, adminId, null,
                "ADMINISTRATOR", "USER", false);
        policies.publish(admin, workspaceId, POLICY);
        downstream.configure(admin, demoUrl);
        downstream.register(admin, "directory", demoUrl + "/directory");
        String developerToken = credentials.issue(tenantId, developerId, workspaceId, sessionId, expiresAt).token();
        String reviewerToken = credentials.issue(tenantId, reviewerId, workspaceId, sessionId, expiresAt).token();
        return new GuestSession(workspaceId, developerToken, reviewerToken, expiresAt, 80);
    }

    private void cleanup() {
        List<UUID> expired = jdbc.query("""
                SELECT tenant_id FROM aegistrace.guest_session
                WHERE expires_at < now() - interval '24 hours'
                ORDER BY expires_at LIMIT 20
                """, (row, index) -> row.getObject(1, UUID.class));
        for (UUID tenant : expired) {
            for (String table : List.of("local_mcp_invocation", "ledger_event", "ledger_head", "approval_request",
                    "execution_reservation", "execution_run", "execution_agent_state",
                    "api_credential", "policy_version", "policy_set", "workspace_downstream",
                    "workspace_mcp_server",
                    "workspace_membership", "principal", "workspace", "guest_session")) {
                jdbc.update("DELETE FROM aegistrace." + table + " WHERE tenant_id = ?", tenant);
            }
            jdbc.update("DELETE FROM aegistrace.tenant WHERE id = ?", tenant);
        }
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record Principal(UUID id, String name, String role) { }
    public record GuestSession(UUID workspaceId, String developerToken, String reviewerToken,
                               Instant expiresAt, int requestLimit) {
        @Override public String toString() {
            return "GuestSession[workspaceId=" + workspaceId + ", tokens=<redacted>]";
        }
    }
}
