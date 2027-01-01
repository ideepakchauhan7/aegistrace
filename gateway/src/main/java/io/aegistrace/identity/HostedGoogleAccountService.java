package io.aegistrace.identity;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HostedGoogleAccountService {
    public static final String SESSION_ACCOUNT_ID = "aegistrace.hostedAccountId";

    private final JdbcTemplate jdbc;

    public HostedGoogleAccountService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Account findOrCreate(String subject, String email, String displayName) {
        if (subject == null || subject.isBlank() || subject.length() > 255
                || email == null || email.isBlank() || email.length() > 320) {
            throw new IllegalArgumentException("A verified Google identity is required");
        }
        String name = displayName == null || displayName.isBlank() ? email : displayName;
        name = name.length() > 160 ? name.substring(0, 160) : name;
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                result -> null, "aegistrace-google:" + subject);
        Account existing = bySubject(subject);
        if (existing != null) {
            jdbc.update("UPDATE aegistrace.hosted_google_account SET email = ?, display_name = ? WHERE id = ?",
                    email, name, existing.id());
            return new Account(existing.id(), existing.tenantId(), existing.workspaceId(),
                    existing.principalId(), email, name);
        }
        UUID accountId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID principalId = UUID.randomUUID();
        jdbc.update("INSERT INTO aegistrace.tenant (id, slug, name) VALUES (?, ?, ?)",
                tenantId, "personal-" + tenantId.toString().replace("-", ""), name);
        jdbc.update("INSERT INTO aegistrace.workspace (id, tenant_id, slug, name) VALUES (?, ?, 'default', 'Private workspace')",
                workspaceId, tenantId);
        jdbc.update("INSERT INTO aegistrace.principal (id, tenant_id, name, kind) VALUES (?, ?, ?, 'USER')",
                principalId, tenantId, name);
        jdbc.update("INSERT INTO aegistrace.workspace_membership (tenant_id, principal_id, workspace_id, role) VALUES (?, ?, ?, 'ADMINISTRATOR')",
                tenantId, principalId, workspaceId);
        jdbc.update("""
                INSERT INTO aegistrace.hosted_google_account
                    (id, google_subject, tenant_id, workspace_id, principal_id, email, display_name)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, accountId, subject, tenantId, workspaceId, principalId, email, name);
        return new Account(accountId, tenantId, workspaceId, principalId, email, name);
    }

    public Account byId(UUID accountId) {
        return jdbc.query("""
                SELECT id, tenant_id, workspace_id, principal_id, email, display_name
                FROM aegistrace.hosted_google_account WHERE id = ?
                """, result -> result.next() ? map(result) : null, accountId);
    }

    private Account bySubject(String subject) {
        return jdbc.query("""
                SELECT id, tenant_id, workspace_id, principal_id, email, display_name
                FROM aegistrace.hosted_google_account WHERE google_subject = ?
                """, result -> result.next() ? map(result) : null, subject);
    }

    private Account map(java.sql.ResultSet result) throws java.sql.SQLException {
        return new Account(result.getObject("id", UUID.class), result.getObject("tenant_id", UUID.class),
                result.getObject("workspace_id", UUID.class), result.getObject("principal_id", UUID.class),
                result.getString("email"), result.getString("display_name"));
    }

    public record Account(UUID id, UUID tenantId, UUID workspaceId, UUID principalId,
                          String email, String displayName) {
        public AuthenticatedActor actor() {
            return new AuthenticatedActor(tenantId, workspaceId, principalId, null,
                    "ADMINISTRATOR", "USER", false);
        }
    }
}
