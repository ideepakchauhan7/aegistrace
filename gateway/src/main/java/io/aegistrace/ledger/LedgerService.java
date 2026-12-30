package io.aegistrace.ledger;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.aegistrace.identity.AuthenticatedActor;
import io.aegistrace.policy.PolicyDecision;
import io.aegistrace.sensitive.SensitiveDataProtection;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerService {

    private static final String GENESIS = "0".repeat(64);

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final SensitiveDataProtection sensitiveData;

    public LedgerService(JdbcTemplate jdbc, ObjectMapper json, SensitiveDataProtection sensitiveData) {
        this.jdbc = jdbc;
        this.json = json.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
        this.sensitiveData = sensitiveData;
    }

    @Transactional
    public void runStarted(AuthenticatedActor actor, UUID runId, Instant expiresAt, int maxCalls) {
        append(actor, "RUN_STARTED", Map.of("runId", runId.toString(), "expiresAt", expiresAt.toString(),
                "maxCalls", maxCalls));
    }

    @Transactional
    public void authorization(AuthenticatedActor actor, UUID actionId, String tool, PolicyDecision decision) {
        Map<String, Object> details = new TreeMap<>();
        details.put("actionId", actionId.toString());
        details.put("tool", sensitiveData.protectText(tool, actor.tenantId()));
        details.put("effect", decision.effect().name());
        details.put("policyVersion", decision.version());
        details.put("ruleId", decision.ruleId());
        append(actor, "AUTHORIZATION", details);
    }

    @Transactional
    public void intent(AuthenticatedActor actor, UUID actionId, String tool, Map<String, Object> arguments,
                       Object runValue, UUID approvalId, PolicyDecision decision) {
        Map<String, Object> details = new TreeMap<>();
        details.put("actionId", actionId.toString());
        details.put("tool", sensitiveData.protectText(tool, actor.tenantId()));
        details.put("argumentsSha256", sha256(canonical(arguments == null ? Map.of() : arguments)));
        details.put("policyVersion", decision.version());
        details.put("ruleId", decision.ruleId());
        details.put("runId", canonicalUuid(runValue));
        details.put("approvalId", approvalId == null ? null : approvalId.toString());
        append(actor, "TOOL_INTENT", details);
    }

    @Transactional
    public void rejected(AuthenticatedActor actor, UUID actionId, String code) {
        append(actor, "TOOL_REJECTED", Map.of("actionId", actionId.toString(), "code", code));
    }

    @Transactional
    public void outcome(AuthenticatedActor actor, UUID actionId, Outcome status, CallToolResult response,
                        String errorCode, long latencyMillis) {
        Map<String, Object> details = new TreeMap<>();
        details.put("actionId", actionId.toString());
        details.put("status", status.name());
        details.put("latencyMillis", Math.max(0, latencyMillis));
        details.put("errorCode", errorCode);
        details.put("response", response == null ? null : sensitiveData.protectResult(response, actor.tenantId()));
        append(actor, "TOOL_OUTCOME", details);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Verification verify(AuthenticatedActor actor) {
        requireReader(actor);
        Head head = jdbc.query("""
                SELECT last_sequence, last_hash FROM aegistrace.ledger_head
                WHERE tenant_id = ? AND workspace_id = ?
                """, result -> result.next() ? new Head(result.getLong(1), result.getString(2)) : null,
                actor.tenantId(), actor.workspaceId());
        List<StoredEvent> events = jdbc.query("""
                SELECT sequence, event_json, previous_hash, event_hash FROM aegistrace.ledger_event
                WHERE tenant_id = ? AND workspace_id = ? ORDER BY sequence
                """, (row, index) -> stored(row), actor.tenantId(), actor.workspaceId());
        long expectedSequence = 1;
        String previous = GENESIS;
        java.util.Set<String> unresolved = new java.util.HashSet<>();
        for (StoredEvent event : events) {
            if (event.sequence() != expectedSequence || !previous.equals(event.previousHash())) {
                return new Verification(false, expectedSequence - 1, expectedSequence,
                        "ORDER_OR_LINK_MISMATCH", unresolved.size());
            }
            try {
                JsonNode parsed = json.readTree(event.json());
                if (!canonical(parsed).equals(event.json())
                        || !sha256(previous + "\n" + event.json()).equals(event.hash())) {
                    return new Verification(false, expectedSequence - 1, expectedSequence,
                            "HASH_MISMATCH", unresolved.size());
                }
                String type = parsed.path("type").asText();
                String actionId = parsed.path("details").path("actionId").asText();
                if ("TOOL_INTENT".equals(type)) {
                    unresolved.add(actionId);
                } else if ("TOOL_OUTCOME".equals(type)) {
                    unresolved.remove(actionId);
                }
            } catch (Exception exception) {
                return new Verification(false, expectedSequence - 1, expectedSequence,
                        "INVALID_EVENT", unresolved.size());
            }
            previous = event.hash();
            expectedSequence++;
        }
        if (head == null && events.isEmpty()) {
            return new Verification(true, 0, null, null, 0);
        }
        if (head == null || head.sequence() != expectedSequence - 1 || !previous.equals(head.hash())) {
            return new Verification(false, expectedSequence - 1, expectedSequence,
                    "HEAD_MISMATCH", unresolved.size());
        }
        return new Verification(true, expectedSequence - 1, null, null, unresolved.size());
    }

    @Transactional(readOnly = true)
    public List<Event> events(AuthenticatedActor actor, long after, int limit) {
        requireReader(actor);
        if (after < 0 || limit < 1 || limit > 200) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Invalid ledger page");
        }
        return jdbc.query("""
                SELECT sequence, event_json, previous_hash, event_hash FROM aegistrace.ledger_event
                WHERE tenant_id = ? AND workspace_id = ? AND sequence > ? ORDER BY sequence LIMIT ?
                """, (row, index) -> {
                    try {
                        return new Event(row.getLong("sequence"), json.readTree(row.getString("event_json")),
                                row.getString("previous_hash"), row.getString("event_hash"));
                    } catch (JsonProcessingException exception) {
                        throw new IllegalStateException("Stored ledger event is invalid", exception);
                    }
                }, actor.tenantId(), actor.workspaceId(), after, limit);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot snapshot(AuthenticatedActor actor, long after, int limit) {
        if (after < 0 || limit < 1 || limit > 100) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Invalid replay window");
        }
        Verification verification = verify(actor);
        if (!verification.valid()) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,
                    "Ledger integrity check failed");
        }
        if (after > verification.checkedEvents()) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Replay start is beyond the ledger head");
        }
        List<RecordedEvent> recorded = jdbc.query("""
                SELECT sequence, event_json, previous_hash, event_hash FROM aegistrace.ledger_event
                WHERE tenant_id = ? AND workspace_id = ? AND sequence > ?
                ORDER BY sequence LIMIT ?
                """, (row, index) -> new RecordedEvent(row.getLong("sequence"), row.getString("event_json"),
                        row.getString("previous_hash"), row.getString("event_hash")),
                actor.tenantId(), actor.workspaceId(), after, limit);
        long bytes = recorded.stream().mapToLong(event ->
                event.eventJson().getBytes(StandardCharsets.UTF_8).length).sum();
        if (bytes > 1_000_000) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "Replay window exceeds one megabyte");
        }
        return new Snapshot(verification.checkedEvents(), recorded);
    }

    private void append(AuthenticatedActor actor, String type, Map<String, Object> details) {
        jdbc.update("""
                INSERT INTO aegistrace.ledger_head (tenant_id, workspace_id, last_hash)
                VALUES (?, ?, ?) ON CONFLICT DO NOTHING
                """, actor.tenantId(), actor.workspaceId(), GENESIS);
        Head head = Objects.requireNonNull(jdbc.query("""
                SELECT last_sequence, last_hash FROM aegistrace.ledger_head
                WHERE tenant_id = ? AND workspace_id = ? FOR UPDATE
                """, result -> result.next() ? new Head(result.getLong(1), result.getString(2)) : null,
                actor.tenantId(), actor.workspaceId()));
        long sequence = head.sequence() + 1;
        Map<String, Object> event = new TreeMap<>();
        event.put("sequence", sequence);
        event.put("type", type);
        event.put("at", Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                .toInstant().toString());
        event.put("principalId", actor.principalId().toString());
        event.put("details", details);
        String serialized = canonical(event);
        String hash = sha256(head.hash() + "\n" + serialized);
        jdbc.update("""
                INSERT INTO aegistrace.ledger_event
                    (tenant_id, workspace_id, sequence, event_json, previous_hash, event_hash)
                VALUES (?, ?, ?, ?, ?, ?)
                """, actor.tenantId(), actor.workspaceId(), sequence, serialized, head.hash(), hash);
        jdbc.update("""
                UPDATE aegistrace.ledger_head SET last_sequence = ?, last_hash = ?
                WHERE tenant_id = ? AND workspace_id = ?
                """, sequence, hash, actor.tenantId(), actor.workspaceId());
    }

    private String canonical(Object value) {
        try {
            return json.writeValueAsString(normalize(json.valueToTree(value)));
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw new IllegalStateException("Ledger event cannot be serialized", exception);
        }
    }

    private static Object normalize(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (node.isObject()) {
            Map<String, Object> sorted = new TreeMap<>();
            node.fields().forEachRemaining(entry -> sorted.put(entry.getKey(), normalize(entry.getValue())));
            return sorted;
        }
        if (node.isArray()) {
            List<Object> values = new java.util.ArrayList<>();
            node.forEach(value -> values.add(normalize(value)));
            return values;
        }
        if (node.isTextual()) return node.textValue();
        if (node.isNumber()) return node.numberValue();
        if (node.isBoolean()) return node.booleanValue();
        throw new IllegalStateException("Unsupported ledger value");
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String canonicalUuid(Object value) {
        if (!(value instanceof String text)) return null;
        try {
            UUID id = UUID.fromString(text);
            return id.toString().equals(text) ? text : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static void requireReader(AuthenticatedActor actor) {
        if (actor.platform() || !("ADMINISTRATOR".equals(actor.role())
                || "SECURITY_REVIEWER".equals(actor.role()) || "AUDITOR".equals(actor.role()))) {
            throw new AccessDeniedException("Ledger access is not permitted");
        }
    }

    private static StoredEvent stored(ResultSet row) throws SQLException {
        return new StoredEvent(row.getLong("sequence"), row.getString("event_json"),
                row.getString("previous_hash"), row.getString("event_hash"));
    }

    public enum Outcome { COMPLETED, FAILED, UNCERTAIN }
    public record Verification(boolean valid, long checkedEvents, Long brokenAt, String reason,
                               int unresolvedIntents) { }
    public record Event(long sequence, JsonNode payload, String previousHash, String hash) { }
    public record RecordedEvent(long sequence, String eventJson, String previousHash, String hash) { }
    public record Snapshot(long headSequence, List<RecordedEvent> events) { }
    private record Head(long sequence, String hash) { }
    private record StoredEvent(long sequence, String json, String previousHash, String hash) { }
}
