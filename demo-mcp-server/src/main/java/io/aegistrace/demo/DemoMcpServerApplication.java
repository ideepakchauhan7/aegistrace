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
import java.util.List;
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
        Tool status = Tool.builder("read_status", Map.of("type", "object", "properties", Map.of()))
                .description("Read the fixed status of the AegisTrace demo MCP server")
                .build();
        McpSyncTool readStatus = McpSyncTool.of(status, (context, request) -> McpSyncResponse.result(
                CallToolResult.builder()
                        .addContent(TextContent.builder("AegisTrace demo MCP server is ready").build())
                        .structuredContent(Map.of("status", "ready", "service", "aegistrace-demo-mcp-server"))
                        .build()));
        McpSyncToolRepository tools = new McpSyncToolRepository() {
            @Override
            public ToolsPage list(io.modelcontextprotocol.modern.server.McpRequestContext context, String cursor) {
                return ToolsPage.of(List.of(readStatus.definition()));
            }

            @Override
            public McpSyncTool find(io.modelcontextprotocol.modern.server.McpRequestContext context, String name) {
                return "read_status".equals(name) ? readStatus : null;
            }
        };
        return McpServer.builder()
                .serverInfo(Implementation.builder("aegistrace-demo-mcp-server", "0.1.0").build())
                .feature(ToolsFeature.ofSync(tools))
                .build();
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
