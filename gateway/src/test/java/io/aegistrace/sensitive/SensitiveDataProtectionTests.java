package io.aegistrace.sensitive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.ImageContent;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SensitiveDataProtectionTests {

    private static final String KEY = "test-bootstrap-token-at-least-32-characters";

    @Test
    void blocksKnownSensitiveValuesAndCredentialFieldsWithoutChangingArguments() {
        SensitiveDataProtection protection = new SensitiveDataProtection(KEY, "customer-1234");
        Map<String, Object> safe = Map.of("verbose", true, "count", 2);
        Map<String, Object> sensitive = Map.of("payload", List.of(Map.of("accessToken", "opaque-value")));

        assertThat(protection.blocksArguments(safe)).isFalse();
        assertThat(protection.blocksArguments(sensitive)).isTrue();
        assertThat(sensitive.get("payload").toString()).contains("opaque-value");
        assertThat(protection.blocksArguments(Map.of("email", "alice@example.com"))).isTrue();
        assertThat(protection.blocksArguments(Map.of("value", "customer-1234"))).isTrue();
        assertThat(protection.blocksArguments(Map.of("value", "Bearer abcdefgh12345678"))).isTrue();
        assertThat(protection.blocksArguments(Map.of("value", "sk-abcdefghijklmnopqrstuv"))).isTrue();
        assertThat(protection.blocksArguments(Map.of("value", "sk_test_abcdefghijklmnopqrstuv"))).isTrue();
        assertThat(protection.blocksArguments(Map.of("value", "-----BEGIN PRIVATE KEY-----\nsecret\n"
                + "-----END PRIVATE KEY-----"))).isTrue();
    }

    @Test
    void redactsTextAndNestedFieldsWithTenantScopedStableTokens() {
        SensitiveDataProtection protection = new SensitiveDataProtection(KEY, "customer-1234");
        UUID tenant = UUID.randomUUID();
        CallToolResult response = CallToolResult.builder()
                .addContent(TextContent.builder("alice@example.com alice@example.com customer-1234 "
                        + "password=clear-text sk-abcdefghijklmnopqrstuv").build())
                .structuredContent(Map.of("rows", List.of(Map.of("email", "alice@example.com",
                        "clientSecret", "opaque-value"))))
                .meta(Map.of("unsafe", "alice@example.com"))
                .build();

        CallToolResult redacted = protection.protectResult(response, tenant);
        String text = ((TextContent) redacted.content().getFirst()).text();
        CallToolResult emailOnly = protection.protectResult(CallToolResult.builder()
                .addContent(TextContent.builder("alice@example.com").build()).build(), tenant);
        String emailToken = ((TextContent) emailOnly.content().getFirst()).text();

        assertThat(redacted.isError()).isNotEqualTo(true);
        assertThat(text).contains(emailToken + " " + emailToken, "[REDACTED:IDENTIFIER:",
                "[REDACTED:CREDENTIAL]", "[REDACTED:API_KEY]")
                .doesNotContain("alice@example.com", "customer-1234", "clear-text", "sk-abcdefghijklmnopqrstuv");
        assertThat(redacted.structuredContent().toString()).contains(emailToken, "[REDACTED:CREDENTIAL]")
                .doesNotContain("opaque-value");
        assertThat(redacted.meta()).isNull();
        String otherTenant = ((TextContent) protection.protectResult(CallToolResult.builder()
                .addContent(TextContent.builder("alice@example.com").build()).build(), UUID.randomUUID())
                .content().getFirst()).text();
        assertThat(otherTenant).isNotEqualTo(emailToken);
    }

    @Test
    void blocksContentThatCannotBeInspectedAndRejectsOverbroadIdentifiers() {
        SensitiveDataProtection protection = new SensitiveDataProtection(KEY, "");
        CallToolResult binary = CallToolResult.builder()
                .addContent(new ImageContent(null, "c2VjcmV0", "image/png", null)).build();

        CallToolResult blocked = protection.protectResult(binary, UUID.randomUUID());
        assertThat(blocked.isError()).isTrue();
        assertThat(blocked.content().toString()).contains("could not be safely inspected")
                .doesNotContain("c2VjcmV0");
        assertThatThrownBy(() -> new SensitiveDataProtection(KEY, "abc"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
