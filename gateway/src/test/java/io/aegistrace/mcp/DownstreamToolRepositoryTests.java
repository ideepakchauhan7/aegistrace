package io.aegistrace.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.aegistrace.execution.ExecutionService;
import io.aegistrace.approval.ApprovalService;
import io.aegistrace.identity.AuthenticatedActor;
import io.aegistrace.identity.IdentityAccess;
import io.aegistrace.ledger.LedgerService;
import io.aegistrace.policy.PolicyDecision;
import io.aegistrace.policy.PolicyDefinition.Effect;
import io.aegistrace.sensitive.SensitiveDataProtection;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.modern.JsonRpc.JSONRPCMessage;
import io.modelcontextprotocol.modern.McpSchema.CallToolOutcome;
import io.modelcontextprotocol.modern.McpSchema.CallToolRequest;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.McpSchema.ListToolsResult;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.McpClientTransport;
import io.modelcontextprotocol.modern.client.transport.McpTransportRequest;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;
import reactor.core.publisher.Flux;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class DownstreamToolRepositoryTests {

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void listsDownstreamDefinitionsAndForwardsNamedArguments() {
        authenticate("DEVELOPER");
        McpSyncClient client = client(false);
        DownstreamToolRepository repository = new DownstreamToolRepository(client, new IdentityAccess(),
                (actor, tool, args) -> new PolicyDecision(Effect.ALLOW, 1, "allow", "Allowed", null), protection(),
                execution(), null, ledger());

        ListToolsResult result = client.listTools().list();
        assertThat(repository.list(null, null).tools()).containsExactlyElementsOf(result.tools());
        McpSyncTool proxied = repository.find(null, "read_status");
        assertThat(proxied).isNotNull();

        @SuppressWarnings("unchecked")
        McpSyncResponse.Result<CallToolOutcome> response = (McpSyncResponse.Result<CallToolOutcome>) proxied.handler()
                .call(null, CallToolRequest.builder("read_status").arguments(Map.of("verbose", true)).build());

        assertThat((CallToolResult) response.result()).satisfies(toolResult -> {
            assertThat(toolResult.isError()).isNotEqualTo(true);
            assertThat(toolResult.structuredContent()).isEqualTo(Map.of("status", "ready"));
        });
    }

    @Test
    void routesNamedRemoteToolsThroughTheSamePolicyBoundary() {
        authenticate("DEVELOPER");
        McpSyncClient original = client(false);
        McpSyncClient named = client(false);
        java.util.concurrent.atomic.AtomicReference<String> evaluated = new java.util.concurrent.atomic.AtomicReference<>();
        DownstreamToolRepository repository = new DownstreamToolRepository(actor -> original,
                actor -> Map.of("github", named), new IdentityAccess(),
                (actor, tool, args) -> {
                    evaluated.set(tool);
                    return new PolicyDecision(Effect.ALLOW, 1, "allow", "Allowed", null);
                }, protection(), execution(), null, ledger());

        assertThat(repository.list(null, null).tools()).extracting(Tool::name)
                .containsExactly("read_status", "github__read_status");
        McpSyncTool proxied = repository.find(null, "github__read_status");
        assertThat(proxied.definition().name()).isEqualTo("github__read_status");
        @SuppressWarnings("unchecked")
        McpSyncResponse.Result<CallToolOutcome> response = (McpSyncResponse.Result<CallToolOutcome>) proxied.handler()
                .call(null, CallToolRequest.builder("github__read_status").arguments(Map.of()).build());
        assertThat(((CallToolResult) response.result()).isError()).isNotEqualTo(true);
        assertThat(evaluated.get()).isEqualTo("github__read_status");
    }

    @Test
    void hidesDownstreamExceptionDetailsFromToolResult() {
        authenticate("DEVELOPER");
        DownstreamToolRepository repository = new DownstreamToolRepository(client(true), new IdentityAccess(),
                (actor, tool, args) -> new PolicyDecision(Effect.ALLOW, 1, "allow", "Allowed", null), protection(),
                execution(), null, ledger());
        McpSyncTool proxied = repository.find(null, "read_status");

        @SuppressWarnings("unchecked")
        McpSyncResponse.Result<CallToolOutcome> response = (McpSyncResponse.Result<CallToolOutcome>) proxied.handler()
                .call(null, CallToolRequest.builder("read_status").arguments(Map.of()).build());
        CallToolResult result = (CallToolResult) response.result();

        assertThat(result.isError()).isTrue();
        assertThat(result.content().toString()).contains("Downstream MCP tool call failed")
                .doesNotContain("internal host and request details");
    }

    @Test
    void auditorCannotExecuteDownstreamTool() {
        authenticate("AUDITOR");
        DownstreamToolRepository repository = new DownstreamToolRepository(client(false), new IdentityAccess(),
                (actor, tool, args) -> new PolicyDecision(Effect.ALLOW, 1, "allow", "Allowed", null), protection(),
                execution(), null, ledger());
        McpSyncTool proxied = repository.find(null, "read_status");

        assertThatThrownBy(() -> proxied.handler().call(null,
                CallToolRequest.builder("read_status").arguments(Map.of()).build()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void deniedPolicyNeverCallsDownstream() {
        authenticate("DEVELOPER");
        DownstreamToolRepository repository = new DownstreamToolRepository(client(true), new IdentityAccess(),
                (actor, tool, args) -> new PolicyDecision(Effect.DENY, 2, "blocked", "Denied by policy", null),
                protection(), execution(), null, ledger());
        McpSyncTool proxied = repository.find(null, "read_status");

        @SuppressWarnings("unchecked")
        McpSyncResponse.Result<CallToolOutcome> response = (McpSyncResponse.Result<CallToolOutcome>) proxied.handler()
                .call(null, CallToolRequest.builder("read_status").arguments(Map.of()).build());
        CallToolResult result = (CallToolResult) response.result();

        assertThat(result.isError()).isTrue();
        assertThat(result.content().toString()).contains("Denied by policy", "policy version 2", "blocked")
                .doesNotContain("Downstream MCP tool call failed");
    }

    @Test
    void approvalPolicyCreatesPendingRequestWithoutCallingDownstream() {
        authenticate("DEVELOPER");
        UUID approvalId = UUID.randomUUID();
        ApprovalService approvals = new ApprovalService(null, new com.fasterxml.jackson.databind.ObjectMapper(),
                Duration.ofMinutes(15)) {
            @Override
            public Approval request(AuthenticatedActor actor, String tool, Map<String, Object> arguments,
                                    Object runValue, PolicyDecision policy) {
                assertThat(tool).isEqualTo("read_status");
                assertThat(arguments).isEqualTo(Map.of("verbose", true));
                return new Approval(approvalId, actor.principalId(), tool, arguments, "hash", null,
                        policy.version(), policy.ruleId(), "PENDING", Instant.now(),
                        Instant.now().plusSeconds(900), null, null, null);
            }
        };
        DownstreamToolRepository repository = new DownstreamToolRepository(client(true), new IdentityAccess(),
                (actor, tool, args) -> new PolicyDecision(Effect.REQUIRE_APPROVAL, 2, "approval", "Review", null),
                protection(), execution(), approvals, ledger());

        @SuppressWarnings("unchecked")
        McpSyncResponse.Result<CallToolOutcome> response = (McpSyncResponse.Result<CallToolOutcome>) repository
                .find(null, "read_status").handler().call(null,
                        CallToolRequest.builder("read_status").arguments(Map.of("verbose", true)).build());

        CallToolResult result = (CallToolResult) response.result();
        assertThat(result.isError()).isTrue();
        assertThat(result.content().toString()).contains("Human approval required", approvalId.toString())
                .doesNotContain("Downstream MCP tool call failed");
    }

    @Test
    void approvedRetryDispatchesOnlyOnce() {
        authenticate("DEVELOPER");
        UUID approvalId = UUID.randomUUID();
        AtomicInteger consumed = new AtomicInteger();
        ApprovalService approvals = new ApprovalService(null, new com.fasterxml.jackson.databind.ObjectMapper(),
                Duration.ofMinutes(15)) {
            @Override
            public void verify(AuthenticatedActor actor, UUID id, String tool, Map<String, Object> arguments,
                               Object runValue, PolicyDecision policy) {
                assertThat(id).isEqualTo(approvalId);
                if (consumed.get() != 0) throw new Rejected("Approval is unavailable for this action");
            }

            @Override
            public void consume(AuthenticatedActor actor, UUID id, String tool, Map<String, Object> arguments,
                                Object runValue, PolicyDecision policy) {
                consumed.incrementAndGet();
            }
        };
        DownstreamToolRepository repository = new DownstreamToolRepository(client(false), new IdentityAccess(),
                (actor, tool, args) -> new PolicyDecision(Effect.REQUIRE_APPROVAL, 2, "approval", "Review", null),
                protection(), execution(), approvals, ledger());
        CallToolRequest request = CallToolRequest.builder("read_status").arguments(Map.of())
                .meta(Map.of("aegistrace/approvalId", approvalId.toString())).build();
        McpSyncTool proxied = repository.find(null, "read_status");

        @SuppressWarnings("unchecked")
        McpSyncResponse.Result<CallToolOutcome> first = (McpSyncResponse.Result<CallToolOutcome>) proxied.handler()
                .call(null, request);
        @SuppressWarnings("unchecked")
        McpSyncResponse.Result<CallToolOutcome> replay = (McpSyncResponse.Result<CallToolOutcome>) proxied.handler()
                .call(null, request);

        assertThat(((CallToolResult) first.result()).isError()).isNotEqualTo(true);
        assertThat(((CallToolResult) replay.result()).isError()).isTrue();
        assertThat(consumed.get()).isEqualTo(1);
    }

    @Test
    void persistsIntentBeforeForwardingAndMarksTransportFailureUncertain() {
        authenticate("DEVELOPER");
        List<String> recorded = new java.util.ArrayList<>();
        LedgerService audit = new LedgerService(null, new com.fasterxml.jackson.databind.ObjectMapper(), protection()) {
            @Override
            public void authorization(AuthenticatedActor actor, UUID actionId, String tool, PolicyDecision decision) {
                recorded.add("AUTHORIZATION");
            }

            @Override
            public void intent(AuthenticatedActor actor, UUID actionId, String tool, Map<String, Object> arguments,
                               Object runValue, UUID approvalId, PolicyDecision decision) {
                recorded.add("TOOL_INTENT");
            }

            @Override
            public void outcome(AuthenticatedActor actor, UUID actionId, Outcome status, CallToolResult response,
                                String errorCode, long latencyMillis) {
                recorded.add(status.name());
            }
        };
        DownstreamToolRepository repository = new DownstreamToolRepository(client(true), new IdentityAccess(),
                (actor, tool, args) -> new PolicyDecision(Effect.ALLOW, 1, "allow", "Allowed", null),
                protection(), execution(), null, audit);

        @SuppressWarnings("unchecked")
        McpSyncResponse.Result<CallToolOutcome> response = (McpSyncResponse.Result<CallToolOutcome>) repository
                .find(null, "read_status").handler().call(null,
                        CallToolRequest.builder("read_status").arguments(Map.of()).build());

        assertThat(((CallToolResult) response.result()).isError()).isTrue();
        assertThat(recorded).containsExactly("AUTHORIZATION", "TOOL_INTENT", "UNCERTAIN");
    }

    @Test
    void ledgerFailurePreventsDownstreamDispatch() {
        authenticate("DEVELOPER");
        LedgerService audit = new LedgerService(null, new com.fasterxml.jackson.databind.ObjectMapper(), protection()) {
            @Override
            public void authorization(AuthenticatedActor actor, UUID actionId, String tool, PolicyDecision decision) { }

            @Override
            public void intent(AuthenticatedActor actor, UUID actionId, String tool, Map<String, Object> arguments,
                               Object runValue, UUID approvalId, PolicyDecision decision) {
                throw new IllegalStateException("database unavailable");
            }
        };
        DownstreamToolRepository repository = new DownstreamToolRepository(client(true), new IdentityAccess(),
                (actor, tool, args) -> new PolicyDecision(Effect.ALLOW, 1, "allow", "Allowed", null),
                protection(), execution(), null, audit);

        @SuppressWarnings("unchecked")
        McpSyncResponse.Result<CallToolOutcome> response = (McpSyncResponse.Result<CallToolOutcome>) repository
                .find(null, "read_status").handler().call(null,
                        CallToolRequest.builder("read_status").arguments(Map.of()).build());

        assertThat(((CallToolResult) response.result()).content().toString())
                .contains("Audit ledger unavailable").doesNotContain("Downstream MCP tool call failed");
    }

    @Test
    void blocksSensitiveArgumentsBeforeDownstreamCall() {
        authenticate("DEVELOPER");
        DownstreamToolRepository repository = new DownstreamToolRepository(client(true), new IdentityAccess(),
                (actor, tool, args) -> new PolicyDecision(Effect.ALLOW, 1, "allow", "Allowed", null), protection(),
                execution(), null, ledger());

        @SuppressWarnings("unchecked")
        McpSyncResponse.Result<CallToolOutcome> response = (McpSyncResponse.Result<CallToolOutcome>) repository
                .find(null, "read_status").handler().call(null, CallToolRequest.builder("read_status")
                        .arguments(Map.of("payload", Map.of("password", "plain-value"))).build());

        CallToolResult result = (CallToolResult) response.result();
        assertThat(result.isError()).isTrue();
        assertThat(result.content().toString()).contains("Tool arguments contain sensitive")
                .doesNotContain("plain-value", "Downstream MCP tool call failed");
    }

    @Test
    void redactsDownstreamTextAndStructuredContent() {
        authenticate("DEVELOPER");
        CallToolResult downstream = CallToolResult.builder()
                .addContent(TextContent.builder("Contact alice@example.com").build())
                .structuredContent(Map.of("apiKey", "plain-value", "status", "ready"))
                .build();
        DownstreamToolRepository repository = new DownstreamToolRepository(client(false, downstream),
                new IdentityAccess(), (actor, tool, args) -> new PolicyDecision(Effect.ALLOW, 1, "allow", "Allowed", null),
                protection(), execution(), null, ledger());

        @SuppressWarnings("unchecked")
        McpSyncResponse.Result<CallToolOutcome> response = (McpSyncResponse.Result<CallToolOutcome>) repository
                .find(null, "read_status").handler().call(null,
                        CallToolRequest.builder("read_status").arguments(Map.of()).build());

        CallToolResult result = (CallToolResult) response.result();
        assertThat(result.isError()).isNotEqualTo(true);
        assertThat(result.content().toString()).contains("[REDACTED:EMAIL:").doesNotContain("alice@example.com");
        assertThat(result.structuredContent()).isEqualTo(Map.of("apiKey", "[REDACTED:CREDENTIAL]", "status", "ready"));
    }

    private static SensitiveDataProtection protection() {
        return new SensitiveDataProtection("test-bootstrap-token-at-least-32-characters", "");
    }

    private static LedgerService ledger() {
        return new LedgerService(null, new com.fasterxml.jackson.databind.ObjectMapper(), protection()) {
            @Override
            public void authorization(AuthenticatedActor actor, UUID actionId, String tool, PolicyDecision decision) { }

            @Override
            public void rejected(AuthenticatedActor actor, UUID actionId, String code) { }

            @Override
            public void intent(AuthenticatedActor actor, UUID actionId, String tool, Map<String, Object> arguments,
                               Object runValue, UUID approvalId, PolicyDecision decision) { }

            @Override
            public void outcome(AuthenticatedActor actor, UUID actionId, Outcome status, CallToolResult response,
                                String errorCode, long latencyMillis) { }
        };
    }

    private static ExecutionService execution() {
        return new ExecutionService(null, null, null, null) {
            @Override
            public Reservation reserve(AuthenticatedActor actor, Object runValue, Integer policyMaxCalls,
                                       Map<String, Object> arguments) {
                return new Reservation(UUID.randomUUID(), Duration.ofSeconds(5));
            }

            @Override
            public boolean responseTooLarge(CallToolResult result) {
                return false;
            }

            @Override
            public void release(UUID reservationId) { }
        };
    }

    private static void authenticate(String role) {
        AuthenticatedActor actor = new AuthenticatedActor(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), role, "AGENT", false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor, null, List.of()));
    }

    private static McpSyncClient client(boolean failCalls) {
        return client(failCalls, CallToolResult.builder()
                .addContent(TextContent.builder("ready").build())
                .structuredContent(Map.of("status", "ready"))
                .build());
    }

    private static McpSyncClient client(boolean failCalls, CallToolResult outcome) {
        Tool status = Tool.builder("read_status", Map.of("type", "object", "properties", Map.of()))
                .description("Read status")
                .build();
        McpSyncTool readStatus = McpSyncTool.of(status, (context, request) -> McpSyncResponse.result(outcome));
        McpSyncToolRepository repository = new McpSyncToolRepository() {
            @Override
            public ToolsPage list(io.modelcontextprotocol.modern.server.McpRequestContext context, String cursor) {
                return ToolsPage.of(List.of(readStatus.definition()));
            }

            @Override
            public McpSyncTool find(io.modelcontextprotocol.modern.server.McpRequestContext context, String name) {
                return "read_status".equals(name) ? readStatus : null;
            }
        };
        McpServer server = McpServer.builder()
                .serverInfo(Implementation.builder("test-downstream", "1.0").build())
                .feature(ToolsFeature.ofSync(repository))
                .build();
        McpClientTransport transport = new McpClientTransport() {
            @Override
            public Flux<JSONRPCMessage> exchange(McpTransportRequest request) {
                if (failCalls && "tools/call".equals(request.method())) {
                    return Flux.error(new IllegalStateException("internal host and request details"));
                }
                return server.handleBlocking(McpTransportContext.EMPTY, request.message())
                        .map(response -> (JSONRPCMessage) (response instanceof io.modelcontextprotocol.modern.server.McpTransportResponse.Result result
                                ? result.response()
                                : ((io.modelcontextprotocol.modern.server.McpTransportResponse.Error) response).response()))
                        .flux();
            }
        };
        return McpClient.sync(transport)
                .clientInfo(Implementation.builder("test-client", "1.0").build())
                .build();
    }
}
