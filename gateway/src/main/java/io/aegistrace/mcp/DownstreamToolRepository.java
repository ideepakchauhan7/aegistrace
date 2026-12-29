package io.aegistrace.mcp;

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

public class DownstreamToolRepository implements McpSyncToolRepository {

    private final McpSyncClient downstream;

    public DownstreamToolRepository(McpSyncClient downstream) {
        this.downstream = downstream;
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
            try {
                CallToolResult response = downstream.tool(tool.name())
                        .arguments(request.arguments())
                        .call();
                return McpSyncResponse.result(response);
            } catch (RuntimeException ignored) {
                return McpSyncResponse.result(CallToolResult.builder()
                        .addContent(TextContent.builder("Downstream MCP tool call failed").build())
                        .isError(true)
                        .build());
            }
        });
    }
}
