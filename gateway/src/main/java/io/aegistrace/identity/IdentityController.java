package io.aegistrace.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class IdentityController {

    private final JdbcTemplate jdbc;
    private final CredentialService credentials;
    private final IdentityAccess access;

    public IdentityController(JdbcTemplate jdbc, CredentialService credentials, IdentityAccess access) {
        this.jdbc = jdbc;
        this.credentials = credentials;
        this.access = access;
    }

    @PostMapping("/tenants")
    @Transactional
    public ResponseEntity<ProvisionedTenant> createTenant(@Valid @RequestBody CreateTenant request) {
        UUID tenantId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID principalId = UUID.randomUUID();
        try {
            jdbc.update("INSERT INTO aegistrace.tenant (id, slug, name) VALUES (?, ?, ?)",
                    tenantId, request.slug(), request.name());
            jdbc.update("INSERT INTO aegistrace.workspace (id, tenant_id, slug, name) VALUES (?, ?, 'default', 'Default')",
                    workspaceId, tenantId);
            jdbc.update("INSERT INTO aegistrace.principal (id, tenant_id, name, kind) VALUES (?, ?, ?, 'USER')",
                    principalId, tenantId, request.adminName());
            jdbc.update("""
                    INSERT INTO aegistrace.workspace_membership (tenant_id, principal_id, workspace_id, role)
                    VALUES (?, ?, ?, 'ADMINISTRATOR')
                    """, tenantId, principalId, workspaceId);
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tenant slug already exists");
        }
        var key = credentials.issue(tenantId, principalId, workspaceId);
        return ResponseEntity.created(URI.create("/api/v1/tenants/" + tenantId))
                .body(new ProvisionedTenant(tenantId, workspaceId, principalId, key.id(), key.token()));
    }

    @GetMapping("/me")
    public AuthenticatedActor me() {
        return access.current();
    }

    @PostMapping("/workspaces")
    @Transactional
    public ResponseEntity<Workspace> createWorkspace(@Valid @RequestBody CreateWorkspace request) {
        UUID tenantId = access.current().tenantId();
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("INSERT INTO aegistrace.workspace (id, tenant_id, slug, name) VALUES (?, ?, ?, ?)",
                    id, tenantId, request.slug(), request.name());
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Workspace slug already exists");
        }
        return ResponseEntity.created(URI.create("/api/v1/workspaces/" + id))
                .body(new Workspace(id, tenantId, request.slug(), request.name()));
    }

    @GetMapping("/workspaces")
    public List<Workspace> workspaces() {
        return jdbc.query("""
                SELECT id, tenant_id, slug, name FROM aegistrace.workspace
                WHERE tenant_id = ? ORDER BY slug
                """, (row, index) -> new Workspace(row.getObject("id", UUID.class),
                        row.getObject("tenant_id", UUID.class), row.getString("slug"), row.getString("name")),
                access.current().tenantId());
    }

    @PostMapping("/memberships")
    @Transactional
    public ResponseEntity<ProvisionedMembership> createMembership(@Valid @RequestBody CreateMembership request) {
        UUID tenantId = access.current().tenantId();
        boolean workspaceExists = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM aegistrace.workspace WHERE id = ? AND tenant_id = ?)
                """, Boolean.class, request.workspaceId(), tenantId));
        if (!workspaceExists) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found");
        }
        UUID principalId = request.principalId();
        if (principalId == null) {
            if (request.name() == null || request.name().isBlank() || request.kind() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name and kind are required for a new principal");
            }
            principalId = UUID.randomUUID();
            try {
                jdbc.update("INSERT INTO aegistrace.principal (id, tenant_id, name, kind) VALUES (?, ?, ?, ?)",
                        principalId, tenantId, request.name(), request.kind().name());
            } catch (DuplicateKeyException exception) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Principal name already exists");
            }
        } else {
            boolean principalExists = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM aegistrace.principal WHERE id = ? AND tenant_id = ?)
                    """, Boolean.class, principalId, tenantId));
            if (!principalExists) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Principal not found");
            }
        }
        try {
            jdbc.update("""
                    INSERT INTO aegistrace.workspace_membership (tenant_id, principal_id, workspace_id, role)
                    VALUES (?, ?, ?, ?)
                    """, tenantId, principalId, request.workspaceId(), request.role().name());
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Membership already exists");
        }
        var key = credentials.issue(tenantId, principalId, request.workspaceId());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new ProvisionedMembership(tenantId, request.workspaceId(), principalId,
                        request.role(), key.id(), key.token()));
    }

    @DeleteMapping("/credentials/{id}")
    public ResponseEntity<Void> revokeCredential(@PathVariable("id") UUID id) {
        if (!credentials.revoke(access.current().tenantId(), id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Credential not found");
        }
        return ResponseEntity.noContent().build();
    }

    public enum Kind { USER, AGENT }
    public enum Role { ADMINISTRATOR, DEVELOPER, SECURITY_REVIEWER, AUDITOR }

    public record CreateTenant(@NotBlank @Pattern(regexp = "[a-z0-9][a-z0-9-]{1,79}") String slug,
                               @NotBlank String name, @NotBlank String adminName) { }
    public record CreateWorkspace(@NotBlank @Pattern(regexp = "[a-z0-9][a-z0-9-]{1,79}") String slug,
                                  @NotBlank String name) { }
    public record CreateMembership(@NotNull UUID workspaceId, UUID principalId, String name,
                                   Kind kind, @NotNull Role role) { }
    public record Workspace(UUID id, UUID tenantId, String slug, String name) { }
    public record ProvisionedTenant(UUID tenantId, UUID workspaceId, UUID principalId,
                                    UUID credentialId, String token) {
        @Override public String toString() {
            return "ProvisionedTenant[tenantId=" + tenantId + ", token=<redacted>]";
        }
    }
    public record ProvisionedMembership(UUID tenantId, UUID workspaceId, UUID principalId,
                                        Role role, UUID credentialId, String token) {
        @Override public String toString() {
            return "ProvisionedMembership[tenantId=" + tenantId + ", token=<redacted>]";
        }
    }
}
