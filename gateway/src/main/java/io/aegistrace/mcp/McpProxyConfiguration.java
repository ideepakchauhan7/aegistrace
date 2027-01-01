package io.aegistrace.mcp;

import io.aegistrace.approval.ApprovalService;
import io.aegistrace.execution.ExecutionService;
import io.aegistrace.identity.IdentityAccess;
import io.aegistrace.ledger.LedgerService;
import io.aegistrace.policy.PolicyEvaluator;
import io.aegistrace.sensitive.SensitiveDataProtection;
import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.modern.client.transport.McpHttpRequestCustomizer;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.transport.HttpServletMcpTransport;
import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import jakarta.servlet.Servlet;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(McpProxyProperties.class)
public class McpProxyConfiguration {

    @Bean
    McpSyncClient downstreamMcpClient(McpProxyProperties properties) {
        var transportBuilder = HttpClientMcpTransport.builder(properties.downstream().url())
                .connectTimeout(properties.downstream().connectTimeout())
                .maxResponseSize(properties.downstream().maxRequestBytes());
        if (org.springframework.util.StringUtils.hasText(properties.downstream().bearerToken())) {
            String bearerToken = properties.downstream().bearerToken();
            transportBuilder.requestCustomizer(McpHttpRequestCustomizer.fromSync(
                    (request, headers, context) -> headers.set("Authorization", "Bearer " + bearerToken)));
        }
        var transport = transportBuilder.build();
        return McpClient.sync(transport)
                .clientInfo(Implementation.builder("aegistrace-gateway", "0.1.0").build())
                .roundTimeout(properties.downstream().requestTimeout())
                .callTimeout(properties.downstream().requestTimeout())
                .build();
    }

    @Bean
    DownstreamToolRepository downstreamToolRepository(WorkspaceDownstreamService downstream, IdentityAccess access,
                                                       PolicyEvaluator policies, SensitiveDataProtection sensitiveData,
                                                       ExecutionService execution, ApprovalService approvals,
                                                       LedgerService ledger) {
        return new DownstreamToolRepository(downstream::clientFor, downstream::namedClients, access, policies,
                sensitiveData, execution, approvals, ledger);
    }

    @Bean
    McpServer aegisTraceMcpServer(DownstreamToolRepository tools) {
        return McpServer.builder()
                .serverInfo(Implementation.builder("aegistrace", "0.1.0").build())
                .feature(ToolsFeature.ofSync(tools))
                .build();
    }

    @Bean
    ServletRegistrationBean<Servlet> mcpServlet(McpServer server, McpProxyProperties properties) {
        HttpServletMcpTransport transport = HttpServletMcpTransport.builder(server)
                .endpoint("/mcp")
                .maxRequestSize(properties.downstream().maxRequestBytes())
                .httpHeaderValidator(serverHeaderValidator(properties))
                .build();
        var registration = new ServletRegistrationBean<Servlet>(transport, "/mcp");
        registration.setName("aegistraceMcpServlet");
        registration.setAsyncSupported(true);
        return registration;
    }

    static DefaultServerTransportSecurityValidator serverHeaderValidator(McpProxyProperties properties) {
        var validator = DefaultServerTransportSecurityValidator.builder();
        properties.server().allowedHosts().forEach(validator::allowedHost);
        properties.server().allowedOrigins().forEach(validator::allowedOrigin);
        return validator.build();
    }
}
