package io.aegistrace.identity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class CredentialService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate jdbc;

    public CredentialService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public AuthenticatedActor authenticate(String token) {
        if (token.length() > 512) {
            return null;
        }
        return jdbc.query("""
                SELECT c.id, c.tenant_id, c.workspace_id, c.principal_id, m.role, p.kind
                FROM aegistrace.api_credential c
                JOIN aegistrace.workspace_membership m
                  ON (c.tenant_id, c.principal_id, c.workspace_id) =
                     (m.tenant_id, m.principal_id, m.workspace_id)
                JOIN aegistrace.principal p ON p.id = c.principal_id AND p.tenant_id = c.tenant_id
                WHERE c.token_hash = ? AND c.revoked_at IS NULL
                """, result -> result.next() ? new AuthenticatedActor(
                        result.getObject("tenant_id", UUID.class),
                        result.getObject("workspace_id", UUID.class),
                        result.getObject("principal_id", UUID.class),
                        result.getObject("id", UUID.class),
                        result.getString("role"), result.getString("kind"), false) : null,
                hash(token));
    }

    public IssuedCredential issue(UUID tenantId, UUID principalId, UUID workspaceId) {
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String token = "agt_" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO aegistrace.api_credential (id, tenant_id, principal_id, workspace_id, token_hash)
                VALUES (?, ?, ?, ?, ?)
                """, id, tenantId, principalId, workspaceId, hash(token));
        return new IssuedCredential(id, token);
    }

    public boolean revoke(UUID tenantId, UUID credentialId) {
        return jdbc.update("""
                UPDATE aegistrace.api_credential SET revoked_at = now()
                WHERE id = ? AND tenant_id = ? AND revoked_at IS NULL
                """, credentialId, tenantId) == 1;
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public record IssuedCredential(UUID id, String token) {
        @Override public String toString() {
            return "IssuedCredential[id=" + id + ", token=<redacted>]";
        }
    }
}
