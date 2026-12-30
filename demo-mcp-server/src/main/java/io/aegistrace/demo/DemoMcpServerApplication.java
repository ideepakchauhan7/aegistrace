package io.aegistrace.demo;

import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;
import io.modelcontextprotocol.modern.server.transport.HttpServletMcpTransport;
import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import jakarta.servlet.Servlet;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class DemoMcpServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(DemoMcpServerApplication.class, args);
    }

    @Bean
    McpServer demoServer() {
        McpSyncTool readStatus = fixed("read_status", "Read the fixed demo status",
                "AegisTrace demo MCP server is ready");
        McpSyncTool readSecret = fixed("read_secret", "Read synthetic data for redaction",
                "Synthetic contact: demo@example.test");
        McpSyncTool blocked = fixed("blocked_status", "Policy-denied demo operation",
                "This result should never pass the gateway policy");
        McpSyncTool approval = fixed("approval_status", "Approval-gated demo operation",
                "Approved demo status");
        Map<String, McpSyncTool> tools = Map.of(
                "read_status", readStatus, "read_secret", readSecret,
                "blocked_status", blocked, "approval_status", approval);
        McpSyncToolRepository repository = new McpSyncToolRepository() {
            @Override
            public ToolsPage list(io.modelcontextprotocol.modern.server.McpRequestContext context, String cursor) {
                return ToolsPage.of(tools.values().stream().map(McpSyncTool::definition).toList());
            }

            @Override
            public McpSyncTool find(io.modelcontextprotocol.modern.server.McpRequestContext context, String name) {
                return tools.get(name);
            }
        };
        return McpServer.builder()
                .serverInfo(Implementation.builder("aegistrace-demo-mcp-server", "0.1.0").build())
                .feature(ToolsFeature.ofSync(repository))
                .build();
    }

    private McpSyncTool fixed(String name, String description, String response) {
        Tool tool = Tool.builder(name, Map.of("type", "object", "properties", Map.of()))
                .description(description)
                .build();
        return McpSyncTool.of(tool, (context, request) -> McpSyncResponse.result(
                CallToolResult.builder()
                        .addContent(TextContent.builder(response).build())
                        .build()));
    }

    @Bean
    ServletRegistrationBean<Servlet> demoMcpServlet(McpServer server) {
        var validator = DefaultServerTransportSecurityValidator.builder()
                .allowedHost("demo-mcp-server:*")
                .allowedHost("localhost:*")
                .allowedHost("127.0.0.1:*");
        HttpServletMcpTransport transport = HttpServletMcpTransport.builder(server)
                .endpoint("/mcp")
                .httpHeaderValidator(validator.build())
                .build();
        var registration = new ServletRegistrationBean<Servlet>(transport, "/mcp");
        registration.setName("demoMcpServlet");
        registration.setAsyncSupported(true);
        return registration;
    }
}
