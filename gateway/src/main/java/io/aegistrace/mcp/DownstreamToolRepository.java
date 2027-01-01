package io.aegistrace.mcp;

import io.aegistrace.approval.ApprovalService;
import io.aegistrace.execution.ExecutionService;
import io.aegistrace.identity.IdentityAccess;
import io.aegistrace.identity.AuthenticatedActor;
import io.aegistrace.ledger.LedgerService;
import io.aegistrace.ledger.LedgerService.Outcome;
import io.aegistrace.policy.PolicyEvaluator;
import io.aegistrace.policy.PolicyDefinition.Effect;
import io.aegistrace.sensitive.SensitiveDataProtection;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.concurrent.TimeUnit;

public class DownstreamToolRepository implements McpSyncToolRepository {

    private static final Logger LOG = LoggerFactory.getLogger(DownstreamToolRepository.class);

    private final Function<AuthenticatedActor, McpSyncClient> downstreamFor;
    private final Function<AuthenticatedActor, Map<String, McpSyncClient>> namedDownstreams;
    private final IdentityAccess access;
    private final PolicyEvaluator policies;
    private final SensitiveDataProtection sensitiveData;
    private final ExecutionService execution;
    private final ApprovalService approvals;
    private final LedgerService ledger;

    public DownstreamToolRepository(McpSyncClient downstream, IdentityAccess access, PolicyEvaluator policies,
                                    SensitiveDataProtection sensitiveData, ExecutionService execution,
                                    ApprovalService approvals, LedgerService ledger) {
        this(actor -> downstream, actor -> Map.of(), access, policies, sensitiveData, execution, approvals, ledger);
    }

    public DownstreamToolRepository(Function<AuthenticatedActor, McpSyncClient> downstreamFor,
                                    IdentityAccess access, PolicyEvaluator policies,
                                    SensitiveDataProtection sensitiveData, ExecutionService execution,
                                    ApprovalService approvals, LedgerService ledger) {
        this(downstreamFor, actor -> Map.of(), access, policies, sensitiveData, execution, approvals, ledger);
    }

    public DownstreamToolRepository(Function<AuthenticatedActor, McpSyncClient> downstreamFor,
                                    Function<AuthenticatedActor, Map<String, McpSyncClient>> namedDownstreams,
                                    IdentityAccess access, PolicyEvaluator policies,
                                    SensitiveDataProtection sensitiveData, ExecutionService execution,
                                    ApprovalService approvals, LedgerService ledger) {
        this.downstreamFor = downstreamFor;
        this.namedDownstreams = namedDownstreams;
        this.access = access;
        this.policies = policies;
        this.sensitiveData = sensitiveData;
        this.execution = execution;
        this.approvals = approvals;
        this.ledger = ledger;
    }

    @Override
    public ToolsPage list(McpRequestContext context, String cursor) {
        if (cursor != null) {
            throw McpException.invalidParams("Unknown tool-list cursor");
        }
        var actor = access.current();
        java.util.List<Tool> tools = new java.util.ArrayList<>(downstreamFor.apply(actor).listTools().list().tools());
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Tool tool : tools) {
            if (!names.add(tool.name())) throw McpException.invalidParams("Duplicate MCP tool name");
        }
        for (var entry : namedDownstreams.apply(actor).entrySet()) {
            for (Tool tool : entry.getValue().listTools().list().tools()) {
                String publicName = entry.getKey() + "__" + tool.name();
                if (!names.add(publicName)) throw McpException.invalidParams("Duplicate MCP tool name");
                tools.add(new Tool(publicName, tool.title(), tool.description(),
                        tool.inputSchema(), tool.outputSchema(), tool.annotations(), tool.meta(), tool.icons()));
            }
        }
        return ToolsPage.of(tools);
    }

    @Override
    public McpSyncTool find(McpRequestContext context, String name) {
        var actor = access.current();
        McpSyncClient downstream = downstreamFor.apply(actor);
        String targetName = name;
        int delimiter = name.indexOf("__");
        if (delimiter > 0) {
            McpSyncClient named = namedDownstreams.apply(actor).get(name.substring(0, delimiter));
            if (named != null) {
                if (downstream.listTools().list().tools().stream().anyMatch(tool -> tool.name().equals(name))) {
                    throw McpException.invalidParams("Ambiguous MCP tool name");
                }
                downstream = named;
                targetName = name.substring(delimiter + 2);
            }
        }
        final String downstreamToolName = targetName;
        final McpSyncClient target = downstream;
        Tool tool = target.listTools().list().tools().stream()
                .filter(candidate -> candidate.name().equals(downstreamToolName))
                .findFirst()
                .orElse(null);
        if (tool == null) {
            return null;
        }
        Tool publicTool = name.equals(tool.name()) ? tool : new Tool(name, tool.title(), tool.description(),
                tool.inputSchema(), tool.outputSchema(), tool.annotations(), tool.meta(), tool.icons());
        return McpSyncTool.of(publicTool, (requestContext, request) -> {
            UUID actionId = UUID.randomUUID();
            if (!actor.canExecuteTools()) {
                try {
                    ledger.rejected(actor, actionId, "ROLE_DENIED");
                } catch (RuntimeException ignored) {
                    // A denied call remains denied if auditing is unavailable.
                }
                access.requireToolExecution();
            }
            var decision = policies.evaluate(actor, name, request.arguments());
            try {
                ledger.authorization(actor, actionId, name, decision);
            } catch (RuntimeException ignored) {
                return McpSyncResponse.result(error("Audit ledger unavailable"));
            }
            if (decision.effect() == Effect.DENY) {
                String explanation = decision.reason() + " (policy version " + decision.version()
                        + (decision.ruleId() == null ? "" : ", rule " + decision.ruleId()) + ")";
                return McpSyncResponse.result(reject(actor, actionId, "POLICY_DENIED", explanation));
            }
            if (sensitiveData.blocksArguments(request.arguments())) {
                return McpSyncResponse.result(reject(actor, actionId, "SENSITIVE_ARGUMENTS",
                        "Tool arguments contain sensitive or uninspectable data"));
            }
            Object runId = request.meta() == null ? null : request.meta().get("aegistrace/runId");
            Object approvalValue = request.meta() == null ? null : request.meta().get("aegistrace/approvalId");
            UUID approvalId = null;
            if (decision.effect() == Effect.REQUIRE_APPROVAL) {
                if (approvalValue == null) {
                    try {
                        var pending = approvals.request(actor, name, request.arguments(), runId, decision);
                        return McpSyncResponse.result(reject(actor, actionId, "APPROVAL_PENDING",
                                "Human approval required; approval ID " + pending.id()
                                        + "; expires " + pending.expiresAt()));
                    } catch (ApprovalService.Rejected rejected) {
                        return McpSyncResponse.result(reject(actor, actionId, "APPROVAL_REQUEST_REJECTED",
                                rejected.getMessage()));
                    } catch (RuntimeException ignored) {
                        return McpSyncResponse.result(reject(actor, actionId, "APPROVAL_UNAVAILABLE",
                                "Approval service is unavailable"));
                    }
                }
                if (!(approvalValue instanceof String text)) {
                    return McpSyncResponse.result(reject(actor, actionId, "INVALID_APPROVAL_ID",
                            "Invalid approval ID"));
                }
                try {
                    approvalId = UUID.fromString(text);
                    if (!approvalId.toString().equals(text)) throw new IllegalArgumentException();
                } catch (IllegalArgumentException exception) {
                    return McpSyncResponse.result(reject(actor, actionId, "INVALID_APPROVAL_ID",
                            "Invalid approval ID"));
                }
            } else if (approvalValue != null) {
                return McpSyncResponse.result(reject(actor, actionId, "UNEXPECTED_APPROVAL",
                        "Approval is not required for this action"));
            }
            if (approvalId != null) {
                try {
                    approvals.verify(actor, approvalId, name, request.arguments(), runId, decision);
                } catch (ApprovalService.Rejected rejected) {
                    return McpSyncResponse.result(reject(actor, actionId, "APPROVAL_REJECTED",
                            rejected.getMessage()));
                } catch (RuntimeException ignored) {
                    return McpSyncResponse.result(reject(actor, actionId, "APPROVAL_UNAVAILABLE",
                            "Approval service is unavailable"));
                }
            }
            ExecutionService.Reservation reservation;
            try {
                reservation = execution.reserve(actor, runId, decision.maxCallsPerRun(), request.arguments());
            } catch (ExecutionService.Rejected rejected) {
                return McpSyncResponse.result(reject(actor, actionId, "EXECUTION_LIMIT", rejected.getMessage()));
            } catch (RuntimeException ignored) {
                return McpSyncResponse.result(reject(actor, actionId, "EXECUTION_UNAVAILABLE",
                        "Execution limits are unavailable"));
            }
            try {
                if (approvalId != null) {
                    try {
                        approvals.consume(actor, approvalId, name, request.arguments(), runId, decision);
                    } catch (ApprovalService.Rejected rejected) {
                        return McpSyncResponse.result(reject(actor, actionId, "APPROVAL_REJECTED",
                                rejected.getMessage()));
                    } catch (RuntimeException ignored) {
                        return McpSyncResponse.result(reject(actor, actionId, "APPROVAL_UNAVAILABLE",
                                "Approval service is unavailable"));
                    }
                }
                try {
                    ledger.intent(actor, actionId, name, request.arguments(), runId, approvalId, decision);
                } catch (RuntimeException ignored) {
                    return McpSyncResponse.result(error("Audit ledger unavailable"));
                }
                long started = System.nanoTime();
                CallToolResult safe;
                try {
                    CallToolResult response = target.tool(downstreamToolName)
                            .arguments(request.arguments())
                            .callTimeout(reservation.timeout())
                            .call();
                    safe = sensitiveData.protectResult(response, actor.tenantId());
                } catch (RuntimeException ignored) {
                    try {
                        ledger.outcome(actor, actionId, Outcome.UNCERTAIN, null, "DOWNSTREAM_CALL_FAILED",
                                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                    } catch (RuntimeException unavailable) {
                        return McpSyncResponse.result(error("Audit ledger unavailable"));
                    }
                    return McpSyncResponse.result(error("Downstream MCP tool call failed"));
                }
                boolean tooLarge = execution.responseTooLarge(safe);
                try {
                    ledger.outcome(actor, actionId,
                            Boolean.TRUE.equals(safe.isError()) ? Outcome.FAILED : Outcome.COMPLETED,
                            tooLarge ? null : safe, tooLarge ? "RESPONSE_SIZE_BUDGET" : null,
                            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                } catch (RuntimeException ignored) {
                    return McpSyncResponse.result(error("Audit ledger unavailable"));
                }
                if (tooLarge) {
                    return McpSyncResponse.result(error("Response size budget exceeded"));
                }
                return McpSyncResponse.result(safe);
            } finally {
                try {
                    execution.release(reservation.id());
                } catch (RuntimeException ignored) {
                    LOG.warn("Execution reservation release failed; its lease will expire");
                }
            }
        });
    }

    private CallToolResult reject(AuthenticatedActor actor, UUID actionId, String code, String message) {
        try {
            ledger.rejected(actor, actionId, code);
            return error(message);
        } catch (RuntimeException ignored) {
            return error("Audit ledger unavailable");
        }
    }

    private static CallToolResult error(String message) {
        return CallToolResult.builder().addContent(TextContent.builder(message).build()).isError(true).build();
    }
}
