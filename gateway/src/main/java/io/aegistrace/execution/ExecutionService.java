package io.aegistrace.execution;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.aegistrace.identity.AuthenticatedActor;
import io.aegistrace.ledger.LedgerService;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExecutionService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ExecutionProperties limits;
    private final LedgerService ledger;

    public ExecutionService(JdbcTemplate jdbc, ObjectMapper json, ExecutionProperties limits,
                            LedgerService ledger) {
        this.jdbc = jdbc;
        this.json = json;
        this.limits = limits;
        this.ledger = ledger;
    }

    @Transactional
    public RunInfo startRun(AuthenticatedActor actor) {
        requireExecutor(actor);
        Instant now = databaseTime();
        createAgentState(actor, now);
        lockAgentState(actor);
        now = databaseTime();
        jdbc.update("""
                DELETE FROM aegistrace.execution_run
                WHERE tenant_id = ? AND principal_id = ? AND expires_at <= ?
                """, actor.tenantId(), actor.principalId(), Timestamp.from(now));
        int active = Objects.requireNonNull(jdbc.queryForObject("""
                SELECT COUNT(*) FROM aegistrace.execution_run
                WHERE tenant_id = ? AND principal_id = ? AND expires_at > ?
                """, Integer.class, actor.tenantId(), actor.principalId(), Timestamp.from(now)));
        if (active >= limits.maxActiveRuns()) {
            throw new Rejected("Active run limit exceeded");
        }
        UUID id = UUID.randomUUID();
        Instant expiresAt = now.plus(limits.maxRunDuration());
        jdbc.update("""
                INSERT INTO aegistrace.execution_run
                    (id, tenant_id, workspace_id, principal_id, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, actor.tenantId(), actor.workspaceId(), actor.principalId(),
                Timestamp.from(now), Timestamp.from(expiresAt));
        ledger.runStarted(actor, id, expiresAt, limits.maxCallsPerRun());
        return new RunInfo(id, expiresAt, limits.maxCallsPerRun());
    }

    @Transactional
    public Reservation reserve(AuthenticatedActor actor, Object runValue, Integer policyMaxCalls,
                               Map<String, Object> arguments) {
        requireExecutor(actor);
        UUID runId = parseRunId(runValue);
        if (policyMaxCalls != null && runId == null) {
            throw new Rejected("This policy requires a run ID");
        }
        if (jsonBytes(arguments == null ? Map.of() : arguments) > limits.maxArgumentBytes()) {
            throw new Rejected("Argument size budget exceeded");
        }
        Instant now = databaseTime();
        createAgentState(actor, now);
        AgentState state = lockAgentState(actor);
        now = databaseTime();
        Instant windowStart = state.windowStart();
        int calls = state.calls();
        if (!now.isBefore(windowStart.plusSeconds(60))) {
            windowStart = now;
            calls = 0;
        }
        if (calls >= limits.maxCallsPerMinute()) {
            throw new Rejected("Agent call rate limit exceeded");
        }
        jdbc.update("""
                DELETE FROM aegistrace.execution_reservation
                WHERE tenant_id = ? AND principal_id = ? AND expires_at <= ?
                """, actor.tenantId(), actor.principalId(), Timestamp.from(now));
        int inFlight = Objects.requireNonNull(jdbc.queryForObject("""
                SELECT COUNT(*) FROM aegistrace.execution_reservation
                WHERE tenant_id = ? AND principal_id = ?
                """, Integer.class, actor.tenantId(), actor.principalId()));
        if (inFlight >= limits.maxConcurrentCalls()) {
            throw new Rejected("Agent concurrency limit exceeded");
        }

        Duration timeout = limits.maxCallDuration();
        if (runId != null) {
            RunState run = jdbc.query("""
                    SELECT expires_at, calls_used FROM aegistrace.execution_run
                    WHERE id = ? AND tenant_id = ? AND workspace_id = ? AND principal_id = ? FOR UPDATE
                    """, result -> result.next()
                    ? new RunState(result.getTimestamp(1).toInstant(), result.getInt(2)) : null,
                    runId, actor.tenantId(), actor.workspaceId(), actor.principalId());
            if (run == null) {
                throw new Rejected("Run not found for this principal and workspace");
            }
            if (!now.isBefore(run.expiresAt())) {
                throw new Rejected("Run duration budget exceeded");
            }
            int maxCalls = policyMaxCalls == null ? limits.maxCallsPerRun()
                    : Math.min(limits.maxCallsPerRun(), policyMaxCalls);
            if (run.callsUsed() >= maxCalls) {
                throw new Rejected("Run call budget exceeded");
            }
            timeout = min(timeout, Duration.between(now, run.expiresAt()));
            jdbc.update("UPDATE aegistrace.execution_run SET calls_used = calls_used + 1 WHERE id = ?", runId);
        }

        jdbc.update("""
                UPDATE aegistrace.execution_agent_state
                SET window_started_at = ?, window_calls = ?
                WHERE tenant_id = ? AND principal_id = ?
                """, Timestamp.from(windowStart), calls + 1,
                actor.tenantId(), actor.principalId());
        UUID reservationId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO aegistrace.execution_reservation
                    (id, tenant_id, principal_id, expires_at)
                VALUES (?, ?, ?, ?)
                """, reservationId, actor.tenantId(), actor.principalId(),
                Timestamp.from(now.plus(timeout).plusSeconds(5)));
        return new Reservation(reservationId, timeout);
    }

    @Transactional
    public void release(UUID reservationId) {
        jdbc.update("DELETE FROM aegistrace.execution_reservation WHERE id = ?", reservationId);
    }

    public boolean responseTooLarge(CallToolResult result) {
        try {
            return jsonBytes(result) > limits.maxResponseBytes();
        } catch (Rejected ignored) {
            return true;
        }
    }

    private void createAgentState(AuthenticatedActor actor, Instant now) {
        jdbc.update("""
                INSERT INTO aegistrace.execution_agent_state
                    (tenant_id, principal_id, window_started_at)
                VALUES (?, ?, ?) ON CONFLICT DO NOTHING
                """, actor.tenantId(), actor.principalId(), Timestamp.from(now));
    }

    private AgentState lockAgentState(AuthenticatedActor actor) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT window_started_at, window_calls FROM aegistrace.execution_agent_state
                WHERE tenant_id = ? AND principal_id = ? FOR UPDATE
                """, (row, index) -> new AgentState(row.getTimestamp(1).toInstant(), row.getInt(2)),
                actor.tenantId(), actor.principalId()));
    }

    private Instant databaseTime() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class)).toInstant();
    }

    private int jsonBytes(Object value) {
        try {
            return json.writeValueAsBytes(value).length;
        } catch (JsonProcessingException exception) {
            throw new Rejected("Execution data could not be measured");
        }
    }

    private static UUID parseRunId(Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new Rejected("Invalid run ID");
        }
        try {
            UUID id = UUID.fromString(text);
            if (!id.toString().equals(text)) {
                throw new IllegalArgumentException();
            }
            return id;
        } catch (IllegalArgumentException exception) {
            throw new Rejected("Invalid run ID");
        }
    }

    private static Duration min(Duration left, Duration right) {
        return left.compareTo(right) <= 0 ? left : right;
    }

    private static void requireExecutor(AuthenticatedActor actor) {
        if (!actor.canExecuteTools()) {
            throw new AccessDeniedException("Tool execution is not permitted");
        }
    }

    public record RunInfo(UUID id, Instant expiresAt, int maxCalls) { }
    public record Reservation(UUID id, Duration timeout) { }
    private record AgentState(Instant windowStart, int calls) { }
    private record RunState(Instant expiresAt, int callsUsed) { }

    public static final class Rejected extends RuntimeException {
        public Rejected(String message) {
            super(message);
        }
    }
}
