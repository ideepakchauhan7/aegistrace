package io.aegistrace.approval;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.aegistrace.identity.AuthenticatedActor;
import io.aegistrace.policy.PolicyDecision;
import io.aegistrace.policy.PolicyDefinition.Effect;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ApprovalService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Duration ttl;

    public ApprovalService(JdbcTemplate jdbc, ObjectMapper json,
                           @Value("${aegistrace.approval.ttl:15m}") Duration ttl) {
        if (ttl == null || ttl.isNegative() || ttl.isZero() || ttl.compareTo(Duration.ofHours(24)) > 0) {
            throw new IllegalArgumentException("Approval TTL must be between 1 nanosecond and 24 hours");
        }
        this.jdbc = jdbc;
        this.json = json.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
        this.ttl = ttl;
    }

    @Transactional
    public Approval request(AuthenticatedActor actor, String tool, Map<String, Object> arguments,
                            Object runValue, PolicyDecision policy) {
        if (!actor.canExecuteTools() || policy.effect() != Effect.REQUIRE_APPROVAL
                || policy.version() < 1 || policy.ruleId() == null) {
            throw new AccessDeniedException("Approval request is not permitted");
        }
        UUID runId = parseRunId(runValue);
        String serialized = serialize(arguments);
        if (serialized.getBytes(StandardCharsets.UTF_8).length > 65_536) {
            throw new Rejected("Approval arguments are too large");
        }
        UUID id = UUID.randomUUID();
        Instant expiresAt = now().plus(ttl);
        jdbc.update("""
                INSERT INTO aegistrace.approval_request
                    (id, tenant_id, workspace_id, requester_id, tool_name, arguments_json,
                     arguments_hash, run_id, policy_version, rule_id, status, expires_at)
                VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, 'PENDING', ?)
                """, id, actor.tenantId(), actor.workspaceId(), actor.principalId(), tool, serialized,
                sha256(serialized), runId, policy.version(), policy.ruleId(), Timestamp.from(expiresAt));
        return get(actor, id);
    }

    @Transactional
    public Approval decide(AuthenticatedActor actor, UUID id, Decision decision) {
        requireReviewer(actor);
        Approval approval = find(actor, id, true);
        if (approval == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Approval not found");
        }
        if (actor.principalId().equals(approval.requesterId())) {
            throw new AccessDeniedException("A requester cannot decide their own approval");
        }
        if (!"PENDING".equals(approval.status()) || !now().isBefore(approval.expiresAt())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Approval is no longer pending");
        }
        Integer activeVersion = jdbc.queryForObject("""
                SELECT active_version FROM aegistrace.policy_set WHERE tenant_id = ? AND workspace_id = ?
                """, Integer.class, actor.tenantId(), actor.workspaceId());
        if (activeVersion == null || activeVersion != approval.policyVersion()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Approval policy is no longer active");
        }
        jdbc.update("""
                UPDATE aegistrace.approval_request SET status = ?, decided_by = ?, decided_at = clock_timestamp()
                WHERE id = ? AND tenant_id = ? AND workspace_id = ? AND status = 'PENDING'
                """, decision == Decision.APPROVE ? "APPROVED" : "REJECTED", actor.principalId(), id,
                actor.tenantId(), actor.workspaceId());
        return get(actor, id);
    }

    @Transactional
    public void verify(AuthenticatedActor actor, UUID id, String tool, Map<String, Object> arguments,
                       Object runValue, PolicyDecision policy) {
        Approval approval = find(actor, id, true);
        if (policy.effect() != Effect.REQUIRE_APPROVAL || policy.ruleId() == null
                || approval == null || !"APPROVED".equals(approval.status())
                || !now().isBefore(approval.expiresAt())
                || !actor.principalId().equals(approval.requesterId())
                || !tool.equals(approval.toolName()) || policy.version() != approval.policyVersion()
                || !policy.ruleId().equals(approval.ruleId())
                || !java.util.Objects.equals(parseRunId(runValue), approval.runId())
                || !sha256(serialize(arguments)).equals(approval.argumentsHash())) {
            throw new Rejected("Approval is unavailable for this action");
        }
    }

    @Transactional
    public void consume(AuthenticatedActor actor, UUID id, String tool, Map<String, Object> arguments,
                        Object runValue, PolicyDecision policy) {
        verify(actor, id, tool, arguments, runValue, policy);
        int changed = jdbc.update("""
                UPDATE aegistrace.approval_request SET status = 'CONSUMED', consumed_at = clock_timestamp()
                WHERE id = ? AND tenant_id = ? AND workspace_id = ? AND status = 'APPROVED'
                  AND policy_version = (SELECT active_version FROM aegistrace.policy_set
                                        WHERE tenant_id = ? AND workspace_id = ?)
                """, id, actor.tenantId(), actor.workspaceId(), actor.tenantId(), actor.workspaceId());
        if (changed != 1) {
            throw new Rejected("Approval is unavailable for this action");
        }
    }

    @Transactional
    public Approval get(AuthenticatedActor actor, UUID id) {
        Approval approval = find(actor, id, false);
        if (approval == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Approval not found");
        }
        if (!reviewer(actor) && !actor.principalId().equals(approval.requesterId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Approval not found");
        }
        return approval;
    }

    @Transactional
    public List<Approval> list(AuthenticatedActor actor) {
        expire(actor);
        String sql = """
                SELECT id, requester_id, tool_name, arguments_json, arguments_hash, run_id,
                       policy_version, rule_id, status, requested_at, expires_at, decided_by, decided_at, consumed_at
                FROM aegistrace.approval_request WHERE tenant_id = ? AND workspace_id = ?
                """ + (reviewer(actor) ? "" : " AND requester_id = ?") + " ORDER BY requested_at DESC LIMIT 100";
        return reviewer(actor) ? jdbc.query(sql, this::map, actor.tenantId(), actor.workspaceId())
                : jdbc.query(sql, this::map, actor.tenantId(), actor.workspaceId(), actor.principalId());
    }

    private Approval find(AuthenticatedActor actor, UUID id, boolean lock) {
        expire(actor);
        return jdbc.query("""
                SELECT id, requester_id, tool_name, arguments_json, arguments_hash, run_id,
                       policy_version, rule_id, status, requested_at, expires_at, decided_by, decided_at, consumed_at
                FROM aegistrace.approval_request WHERE id = ? AND tenant_id = ? AND workspace_id = ?
                """ + (lock ? " FOR UPDATE" : ""), result -> result.next() ? map(result, 0) : null,
                id, actor.tenantId(), actor.workspaceId());
    }

    private Approval map(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> arguments = json.readValue(row.getString("arguments_json"), Map.class);
            Timestamp decided = row.getTimestamp("decided_at");
            Timestamp consumed = row.getTimestamp("consumed_at");
            return new Approval(row.getObject("id", UUID.class), row.getObject("requester_id", UUID.class),
                    row.getString("tool_name"), arguments, row.getString("arguments_hash"),
                    row.getObject("run_id", UUID.class), row.getInt("policy_version"), row.getString("rule_id"),
                    row.getString("status"), row.getTimestamp("requested_at").toInstant(),
                    row.getTimestamp("expires_at").toInstant(), row.getObject("decided_by", UUID.class),
                    decided == null ? null : decided.toInstant(), consumed == null ? null : consumed.toInstant());
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored approval arguments are invalid", exception);
        }
    }

    private void expire(AuthenticatedActor actor) {
        jdbc.update("""
                UPDATE aegistrace.approval_request SET status = 'EXPIRED'
                WHERE tenant_id = ? AND workspace_id = ?
                  AND status IN ('PENDING', 'APPROVED') AND expires_at <= clock_timestamp()
                """, actor.tenantId(), actor.workspaceId());
    }

    private Instant now() {
        return java.util.Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                .toInstant();
    }

    private String serialize(Map<String, Object> arguments) {
        try {
            return json.writeValueAsString(arguments == null ? Map.of() : arguments);
        } catch (JsonProcessingException exception) {
            throw new Rejected("Approval arguments cannot be inspected");
        }
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static UUID parseRunId(Object value) {
        if (value == null) return null;
        if (!(value instanceof String text)) throw new Rejected("Invalid run ID");
        try {
            UUID id = UUID.fromString(text);
            if (!id.toString().equals(text)) throw new IllegalArgumentException();
            return id;
        } catch (IllegalArgumentException exception) {
            throw new Rejected("Invalid run ID");
        }
    }

    private static boolean reviewer(AuthenticatedActor actor) {
        return "SECURITY_REVIEWER".equals(actor.role()) || "ADMINISTRATOR".equals(actor.role());
    }

    private static void requireReviewer(AuthenticatedActor actor) {
        if (actor.platform() || !reviewer(actor)) {
            throw new AccessDeniedException("Approval decision is not permitted");
        }
    }

    public enum Decision { APPROVE, REJECT }
    public record Approval(UUID id, UUID requesterId, String toolName, Map<String, Object> arguments,
                           String argumentsHash, UUID runId, int policyVersion, String ruleId, String status,
                           Instant requestedAt, Instant expiresAt, UUID decidedBy, Instant decidedAt,
                           Instant consumedAt) { }

    public static final class Rejected extends RuntimeException {
        public Rejected(String message) { super(message); }
    }
}
