package io.aegistrace.mcp;

import io.aegistrace.approval.ApprovalService;
import io.aegistrace.execution.ExecutionService;
import io.aegistrace.identity.IdentityAccess;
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
import java.util.UUID;

public class DownstreamToolRepository implements McpSyncToolRepository {

    private static final Logger LOG = LoggerFactory.getLogger(DownstreamToolRepository.class);

    private final McpSyncClient downstream;
    private final IdentityAccess access;
    private final PolicyEvaluator policies;
    private final SensitiveDataProtection sensitiveData;
    private final ExecutionService execution;
    private final ApprovalService approvals;

    public DownstreamToolRepository(McpSyncClient downstream, IdentityAccess access, PolicyEvaluator policies,
                                    SensitiveDataProtection sensitiveData, ExecutionService execution,
                                    ApprovalService approvals) {
        this.downstream = downstream;
        this.access = access;
        this.policies = policies;
        this.sensitiveData = sensitiveData;
        this.execution = execution;
        this.approvals = approvals;
    }

    @Override
    public ToolsPage list(McpRequestContext context, String cursor) {
        if (cursor != null) {
            throw McpException.invalidParams("Unknown tool-list cursor");
        }
        var tools = downstream.listTools().list().tools();
        return ToolsPage.of(tools);
    }

    @Override
    public McpSyncTool find(McpRequestContext context, String name) {
        Tool tool = downstream.listTools().list().tools().stream()
                .filter(candidate -> candidate.name().equals(name))
                .findFirst()
                .orElse(null);
        if (tool == null) {
            return null;
        }
        return McpSyncTool.of(tool, (requestContext, request) -> {
            access.requireToolExecution();
            var decision = policies.evaluate(access.current(), tool.name(), request.arguments());
            if (decision.effect() == Effect.DENY) {
                String explanation = decision.reason() + " (policy version " + decision.version()
                        + (decision.ruleId() == null ? "" : ", rule " + decision.ruleId()) + ")";
                return McpSyncResponse.result(CallToolResult.builder()
                        .addContent(TextContent.builder(explanation).build())
                        .isError(true)
                        .build());
            }
            if (sensitiveData.blocksArguments(request.arguments())) {
                return McpSyncResponse.result(CallToolResult.builder()
                        .addContent(TextContent.builder("Tool arguments contain sensitive or uninspectable data").build())
                        .isError(true).build());
            }
            Object runId = request.meta() == null ? null : request.meta().get("aegistrace/runId");
            Object approvalValue = request.meta() == null ? null : request.meta().get("aegistrace/approvalId");
            UUID approvalId = null;
            if (decision.effect() == Effect.REQUIRE_APPROVAL) {
                if (approvalValue == null) {
                    try {
                        var pending = approvals.request(access.current(), tool.name(), request.arguments(), runId,
                                decision);
                        return McpSyncResponse.result(error("Human approval required; approval ID " + pending.id()
                                + "; expires " + pending.expiresAt()));
                    } catch (ApprovalService.Rejected rejected) {
                        return McpSyncResponse.result(error(rejected.getMessage()));
                    } catch (RuntimeException ignored) {
                        return McpSyncResponse.result(error("Approval service is unavailable"));
                    }
                }
                if (!(approvalValue instanceof String text)) {
                    return McpSyncResponse.result(error("Invalid approval ID"));
                }
                try {
                    approvalId = UUID.fromString(text);
                    if (!approvalId.toString().equals(text)) throw new IllegalArgumentException();
                } catch (IllegalArgumentException exception) {
                    return McpSyncResponse.result(error("Invalid approval ID"));
                }
            } else if (approvalValue != null) {
                return McpSyncResponse.result(error("Approval is not required for this action"));
            }
            if (approvalId != null) {
                try {
                    approvals.verify(access.current(), approvalId, tool.name(), request.arguments(), runId, decision);
                } catch (ApprovalService.Rejected rejected) {
                    return McpSyncResponse.result(error(rejected.getMessage()));
                } catch (RuntimeException ignored) {
                    return McpSyncResponse.result(error("Approval service is unavailable"));
                }
            }
            ExecutionService.Reservation reservation;
            try {
                reservation = execution.reserve(access.current(), runId, decision.maxCallsPerRun(), request.arguments());
            } catch (ExecutionService.Rejected rejected) {
                return McpSyncResponse.result(error(rejected.getMessage()));
            } catch (RuntimeException ignored) {
                return McpSyncResponse.result(error("Execution limits are unavailable"));
            }
            try {
                if (approvalId != null) {
                    try {
                        approvals.consume(access.current(), approvalId, tool.name(), request.arguments(), runId,
                                decision);
                    } catch (ApprovalService.Rejected rejected) {
                        return McpSyncResponse.result(error(rejected.getMessage()));
                    } catch (RuntimeException ignored) {
                        return McpSyncResponse.result(error("Approval service is unavailable"));
                    }
                }
                CallToolResult response = downstream.tool(tool.name())
                        .arguments(request.arguments())
                        .callTimeout(reservation.timeout())
                        .call();
                CallToolResult safe = sensitiveData.protectResult(response, access.current().tenantId());
                if (execution.responseTooLarge(safe)) {
                    return McpSyncResponse.result(error("Response size budget exceeded"));
                }
                return McpSyncResponse.result(safe);
            } catch (RuntimeException ignored) {
                return McpSyncResponse.result(error("Downstream MCP tool call failed"));
            } finally {
                try {
                    execution.release(reservation.id());
                } catch (RuntimeException ignored) {
                    LOG.warn("Execution reservation release failed; its lease will expire");
                }
            }
        });
    }

    private static CallToolResult error(String message) {
        return CallToolResult.builder().addContent(TextContent.builder(message).build()).isError(true).build();
    }
}
