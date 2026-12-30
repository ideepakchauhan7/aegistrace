package io.aegistrace.sensitive;

import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.Content;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class SensitiveDataProtection {

    private static final Pattern EMAIL = Pattern.compile(
            "(?i)(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(?![A-Za-z0-9.-])");
    private static final Pattern API_KEY = Pattern.compile(
            "\\b(?:sk-[A-Za-z0-9_-]{16,}|sk_(?:test|live)_[A-Za-z0-9]{16,}|gh[pousr]_[A-Za-z0-9_]{20,}"
                    + "|github_pat_[A-Za-z0-9_]{20,}|AKIA[0-9A-Z]{16})\\b");
    private static final Pattern PRIVATE_KEY = Pattern.compile(
            "(?s)-----BEGIN [^-]*PRIVATE KEY-----.*?-----END [^-]*PRIVATE KEY-----");
    private static final Pattern AUTH_HEADER = Pattern.compile("(?i)\\b(?:Bearer|Basic)\\s+([A-Za-z0-9._~+/-]{8,})");
    private static final Pattern ASSIGNMENT = Pattern.compile(
            "(?i)\\b(?:password|passphrase|client[_-]?secret|secret|api[_-]?key|access[_-]?token|"
                    + "refresh[_-]?token|token|authorization|credential|private[_-]?key)\\b[\\\"']?\\s*"
                    + "(?:[:=]|\\bis\\b)\\s*(?:\\\"([^\\\"]+)\\\"|'([^']+)'|([^\\s,;]+))");
    private static final Pattern CREDENTIAL_FIELD = Pattern.compile(
            "(?i)(?:.*(?:password|passphrase|secret|apikey|token|credential|privatekey|authorization|cookie))");
    private static final Comparator<Finding> FINDING_ORDER = Comparator.comparingInt(Finding::start)
            .thenComparing(Comparator.comparingInt(Finding::end).reversed());

    private final byte[] key;
    private final List<String> identifiers;

    public SensitiveDataProtection(@Value("${aegistrace.bootstrap-token}") String bootstrapToken,
                                   @Value("${aegistrace.sensitive-data.identifiers:}") String configuredIdentifiers) {
        if (bootstrapToken == null || bootstrapToken.length() < 32) {
            throw new IllegalArgumentException("A bootstrap token of at least 32 characters is required");
        }
        this.key = bootstrapToken.getBytes(StandardCharsets.UTF_8);
        this.identifiers = Arrays.stream(configuredIdentifiers.split(",", -1)).map(String::trim)
                .filter(value -> !value.isEmpty()).distinct().toList();
        if (identifiers.stream().anyMatch(value -> value.length() < 4 || value.length() > 128)) {
            throw new IllegalArgumentException("Configured sensitive identifiers must contain 4 to 128 characters");
        }
    }

    public boolean blocksArguments(Map<String, Object> arguments) {
        try {
            return containsSensitive(arguments == null ? Map.of() : arguments, 0);
        } catch (RuntimeException ignored) {
            return true;
        }
    }

    public String protectText(String text, UUID tenantId) {
        if (tenantId == null) {
            throw new IllegalArgumentException("Tenant is required");
        }
        return redact(text, tenantId);
    }

    public CallToolResult protectResult(CallToolResult result, UUID tenantId) {
        try {
            if (result == null || tenantId == null) {
                throw new IllegalArgumentException();
            }
            List<Content> content = null;
            if (result.content() != null) {
                content = new ArrayList<>();
                for (Content part : result.content()) {
                    if (!(part instanceof TextContent text) || text.text() == null) {
                        throw new IllegalArgumentException();
                    }
                    content.add(new TextContent(null, redact(text.text(), tenantId), null));
                }
            }
            return new CallToolResult(content, redactValue(result.structuredContent(), tenantId, 0),
                    result.isError(), redact(result.resultType(), tenantId), null);
        } catch (RuntimeException ignored) {
            return CallToolResult.builder()
                    .addContent(TextContent.builder("Downstream MCP tool result could not be safely inspected").build())
                    .isError(true).build();
        }
    }

    private boolean containsSensitive(Object value, int depth) {
        if (depth > 32) {
            throw new IllegalArgumentException();
        }
        if (value == null || value instanceof Number || value instanceof Boolean) {
            return false;
        }
        if (value instanceof String text) {
            return !findings(text).isEmpty();
        }
        if (value instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String name) || containsSensitive(name, depth + 1)
                        || entry.getValue() != null && credentialField(name)
                        || containsSensitive(entry.getValue(), depth + 1)) {
                    return true;
                }
            }
            return false;
        }
        if (value instanceof List<?> list) {
            return list.stream().anyMatch(item -> containsSensitive(item, depth + 1));
        }
        throw new IllegalArgumentException();
    }

    private Object redactValue(Object value, UUID tenantId, int depth) {
        if (depth > 32) {
            throw new IllegalArgumentException();
        }
        if (value == null || value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof String text) {
            return redact(text, tenantId);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (var entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String name) || !findings(name).isEmpty()) {
                    throw new IllegalArgumentException();
                }
                result.put(name, entry.getValue() != null && credentialField(name)
                        ? "[REDACTED:CREDENTIAL]" : redactValue(entry.getValue(), tenantId, depth + 1));
            }
            return result;
        }
        if (value instanceof List<?> list) {
            List<Object> result = new ArrayList<>(list.size());
            for (Object item : list) {
                result.add(redactValue(item, tenantId, depth + 1));
            }
            return result;
        }
        throw new IllegalArgumentException();
    }

    private static boolean credentialField(String name) {
        return CREDENTIAL_FIELD.matcher(name.replaceAll("[^A-Za-z0-9]", "")).matches();
    }

    private String redact(String text, UUID tenantId) {
        if (text == null) {
            return null;
        }
        List<Finding> found = findings(text);
        if (found.isEmpty()) {
            return text;
        }
        found.sort(FINDING_ORDER);
        List<Finding> merged = new ArrayList<>();
        for (Finding next : found) {
            if (!merged.isEmpty() && next.start() < merged.getLast().end()) {
                Finding previous = merged.removeLast();
                merged.add(new Finding(previous.start(), Math.max(previous.end(), next.end()),
                        previous.kind().ordinal() <= next.kind().ordinal() ? previous.kind() : next.kind()));
            } else {
                merged.add(next);
            }
        }
        StringBuilder output = new StringBuilder();
        int cursor = 0;
        for (Finding finding : merged) {
            output.append(text, cursor, finding.start());
            output.append(token(finding.kind(), text.substring(finding.start(), finding.end()), tenantId));
            cursor = finding.end();
        }
        return output.append(text, cursor, text.length()).toString();
    }

    private String token(Kind kind, String original, UUID tenantId) {
        if (kind == Kind.CREDENTIAL || kind == Kind.API_KEY) {
            return "[REDACTED:" + kind + "]";
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] digest = mac.doFinal((tenantId + ":" + kind + ":" + original)
                    .getBytes(StandardCharsets.UTF_8));
            return "[REDACTED:" + kind + ":" + HexFormat.of().formatHex(digest, 0, 12) + "]";
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Redaction is unavailable");
        }
    }

    private List<Finding> findings(String text) {
        List<Finding> result = new ArrayList<>();
        Matcher assigned = ASSIGNMENT.matcher(text);
        while (assigned.find()) {
            int group = assigned.group(1) != null ? 1 : assigned.group(2) != null ? 2 : 3;
            result.add(new Finding(assigned.start(group), assigned.end(group), Kind.CREDENTIAL));
        }
        Matcher header = AUTH_HEADER.matcher(text);
        while (header.find()) {
            result.add(new Finding(header.start(1), header.end(1), Kind.CREDENTIAL));
        }
        Matcher privateKey = PRIVATE_KEY.matcher(text);
        while (privateKey.find()) {
            result.add(new Finding(privateKey.start(), privateKey.end(), Kind.CREDENTIAL));
        }
        Matcher apiKey = API_KEY.matcher(text);
        while (apiKey.find()) {
            result.add(new Finding(apiKey.start(), apiKey.end(), Kind.API_KEY));
        }
        Matcher email = EMAIL.matcher(text);
        while (email.find()) {
            result.add(new Finding(email.start(), email.end(), Kind.EMAIL));
        }
        for (String identifier : identifiers) {
            int index = text.indexOf(identifier);
            while (index >= 0) {
                result.add(new Finding(index, index + identifier.length(), Kind.IDENTIFIER));
                index = text.indexOf(identifier, index + 1);
            }
        }
        return result;
    }

    private enum Kind { CREDENTIAL, API_KEY, EMAIL, IDENTIFIER }
    private record Finding(int start, int end, Kind kind) { }
}
