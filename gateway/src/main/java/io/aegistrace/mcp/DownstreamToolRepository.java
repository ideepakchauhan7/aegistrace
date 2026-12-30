package io.aegistrace.mcp;

import io.aegistrace.execution.ExecutionService;
import io.aegistrace.identity.IdentityAccess;
import io.aegistrace.policy.PolicyEvaluator;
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

public class DownstreamToolRepository implements McpSyncToolRepository {

    private static final Logger LOG = LoggerFactory.getLogger(DownstreamToolRepository.class);

    private final McpSyncClient downstream;
    private final IdentityAccess access;
    private final PolicyEvaluator policies;
    private final SensitiveDataProtection sensitiveData;
    private final ExecutionService execution;

    public DownstreamToolRepository(McpSyncClient downstream, IdentityAccess access, PolicyEvaluator policies,
                                    SensitiveDataProtection sensitiveData, ExecutionService execution) {
        this.downstream = downstream;
        this.access = access;
        this.policies = policies;
        this.sensitiveData = sensitiveData;
        this.execution = execution;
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
            if (!decision.permitsExecution()) {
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
            ExecutionService.Reservation reservation;
            try {
                Object runId = request.meta() == null ? null : request.meta().get("aegistrace/runId");
                reservation = execution.reserve(access.current(), runId, decision.maxCallsPerRun(), request.arguments());
            } catch (ExecutionService.Rejected rejected) {
                return McpSyncResponse.result(error(rejected.getMessage()));
            } catch (RuntimeException ignored) {
                return McpSyncResponse.result(error("Execution limits are unavailable"));
            }
            try {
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
