package io.aegistrace.mcp;

import io.aegistrace.approval.ApprovalService;
import io.aegistrace.execution.ExecutionService;
import io.aegistrace.identity.AuthenticatedActor;
import io.aegistrace.identity.IdentityAccess;
import io.aegistrace.ledger.LedgerService;
import io.aegistrace.ledger.LedgerService.Outcome;
import io.aegistrace.policy.PolicyDefinition.Effect;
import io.aegistrace.policy.PolicyEvaluator;
import io.aegistrace.sensitive.SensitiveDataProtection;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Authorizes a local connector before it invokes a tool on the user's computer. */
@RestController
@RequestMapping("/api/v1/mcp/local/invocations")
public class LocalMcpInvocationController {
    private final IdentityAccess access;
    private final PolicyEvaluator policies;
    private final SensitiveDataProtection sensitiveData;
    private final ExecutionService execution;
    private final ApprovalService approvals;
    private final LedgerService ledger;
    private final JdbcTemplate jdbc;

    public LocalMcpInvocationController(IdentityAccess access, PolicyEvaluator policies,
                                        SensitiveDataProtection sensitiveData, ExecutionService execution,
                                        ApprovalService approvals, LedgerService ledger, JdbcTemplate jdbc) {
        this.access = access;
        this.policies = policies;
        this.sensitiveData = sensitiveData;
        this.execution = execution;
        this.approvals = approvals;
        this.ledger = ledger;
        this.jdbc = jdbc;
    }

    @PostMapping
    @Transactional
    public Authorization authorize(@Valid @RequestBody Intent request) {
        AuthenticatedActor actor = access.current();
        if (!actor.canExecuteTools()) {
            throw new AccessDeniedException("Tool execution is not permitted");
        }
        if (!request.server().matches("[a-z0-9][a-z0-9-]{0,39}")
                || request.tool().length() > 128 || request.tool().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid local MCP tool identity");
        }
        String toolName = request.server() + "__" + request.tool();
        Map<String, Object> arguments = request.arguments() == null ? Map.of() : request.arguments();
        UUID actionId = UUID.randomUUID();
        var decision = policies.evaluate(actor, toolName, arguments);
        ledger.authorization(actor, actionId, toolName, decision);
        if (decision.effect() == Effect.DENY) {
            return deny(actor, actionId, "POLICY_DENIED", decision.reason());
        }
        if (sensitiveData.blocksArguments(arguments)) {
            return deny(actor, actionId, "SENSITIVE_ARGUMENTS", "Tool arguments contain sensitive data");
        }
        UUID approvalId = null;
        if (decision.effect() == Effect.REQUIRE_APPROVAL) {
            if (request.approvalId() == null) {
                var pending = approvals.request(actor, toolName, arguments, request.runId(), decision);
                return deny(actor, actionId, "APPROVAL_PENDING", "Approval ID " + pending.id());
            }
            try {
                approvalId = UUID.fromString(request.approvalId());
            } catch (IllegalArgumentException invalid) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid approval ID");
            }
            approvals.verify(actor, approvalId, toolName, arguments, request.runId(), decision);
        } else if (request.approvalId() != null) {
            return deny(actor, actionId, "UNEXPECTED_APPROVAL", "Approval is not required");
        }
        ExecutionService.Reservation reservation = execution.reserve(
                actor, request.runId(), decision.maxCallsPerRun(), arguments);
        if (approvalId != null) {
            approvals.consume(actor, approvalId, toolName, arguments, request.runId(), decision);
        }
        ledger.intent(actor, actionId, toolName, arguments, request.runId(), approvalId, decision);
        jdbc.update("""
                INSERT INTO aegistrace.local_mcp_invocation
                    (id, tenant_id, workspace_id, principal_id, reservation_id, expires_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, actionId, actor.tenantId(), actor.workspaceId(), actor.principalId(),
                reservation.id(), Timestamp.from(Instant.now().plus(reservation.timeout())));
        return new Authorization(true, actionId, reservation.timeout().toMillis(), null, null);
    }

    @PostMapping("/{id}/complete")
    @Transactional
    public CallToolResult complete(@PathVariable("id") UUID id, @Valid @RequestBody Completion request) {
        AuthenticatedActor actor = access.current();
        Pending pending = jdbc.query("""
                SELECT reservation_id, started_at, expires_at
                FROM aegistrace.local_mcp_invocation
                WHERE id = ? AND tenant_id = ? AND workspace_id = ? AND principal_id = ?
                FOR UPDATE
                """, rows -> rows.next() ? new Pending(rows.getObject(1, UUID.class),
                        rows.getTimestamp(2).toInstant(), rows.getTimestamp(3).toInstant()) : null,
                id, actor.tenantId(), actor.workspaceId(), actor.principalId());
        if (pending == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Invocation not found");
        }
        if (!Instant.now().isBefore(pending.expiresAt())) {
            ledger.outcome(actor, id, Outcome.UNCERTAIN, null, "LOCAL_TOOL_TIMEOUT", elapsed(pending));
            jdbc.update("DELETE FROM aegistrace.local_mcp_invocation WHERE id = ?", id);
            execution.release(pending.reservationId());
            return CallToolResult.builder().addContent(io.modelcontextprotocol.modern.McpSchema.TextContent
                    .builder("Local MCP call timed out").build()).isError(true).build();
        }
        if (request.result() == null) {
            ledger.outcome(actor, id, Outcome.UNCERTAIN, null, "LOCAL_TOOL_FAILED", elapsed(pending));
            jdbc.update("DELETE FROM aegistrace.local_mcp_invocation WHERE id = ?", id);
            execution.release(pending.reservationId());
            return CallToolResult.builder().addContent(io.modelcontextprotocol.modern.McpSchema.TextContent
                    .builder("Local MCP tool failed").build()).isError(true).build();
        }
        CallToolResult safe = sensitiveData.protectResult(request.result(), actor.tenantId());
        boolean tooLarge = execution.responseTooLarge(safe);
        ledger.outcome(actor, id, Boolean.TRUE.equals(safe.isError()) ? Outcome.FAILED : Outcome.COMPLETED,
                tooLarge ? null : safe, tooLarge ? "RESPONSE_SIZE_BUDGET" : null, elapsed(pending));
        jdbc.update("DELETE FROM aegistrace.local_mcp_invocation WHERE id = ?", id);
        execution.release(pending.reservationId());
        if (tooLarge) {
            return CallToolResult.builder().addContent(io.modelcontextprotocol.modern.McpSchema.TextContent
                    .builder("Response size budget exceeded").build()).isError(true).build();
        }
        return safe;
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(ExecutionService.Rejected.class)
    public Authorization executionRejected(ExecutionService.Rejected rejected) {
        AuthenticatedActor actor = access.current();
        ledger.rejected(actor, UUID.randomUUID(), "EXECUTION_LIMIT");
        return new Authorization(false, null, null, "EXECUTION_LIMIT", rejected.getMessage());
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(ApprovalService.Rejected.class)
    public Authorization approvalRejected(ApprovalService.Rejected rejected) {
        AuthenticatedActor actor = access.current();
        ledger.rejected(actor, UUID.randomUUID(), "APPROVAL_REJECTED");
        return new Authorization(false, null, null, "APPROVAL_REJECTED", rejected.getMessage());
    }

    private Authorization deny(AuthenticatedActor actor, UUID actionId, String code, String message) {
        ledger.rejected(actor, actionId, code);
        return new Authorization(false, null, null, code, message);
    }

    private long elapsed(Pending pending) {
        return Math.max(0, java.time.Duration.between(pending.startedAt(), Instant.now()).toMillis());
    }

    public record Intent(@NotBlank String server, @NotBlank String tool, Map<String, Object> arguments,
                         Object runId, String approvalId) { }
    public record Completion(CallToolResult result) { }
    public record Authorization(boolean allowed, UUID invocationId, Long timeoutMillis,
                                String code, String message) { }
    private record Pending(UUID reservationId, Instant startedAt, Instant expiresAt) { }
}
