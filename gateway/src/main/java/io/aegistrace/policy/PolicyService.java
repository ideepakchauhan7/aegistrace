package io.aegistrace.policy;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.aegistrace.identity.AuthenticatedActor;
import io.aegistrace.policy.PolicyDefinition.Effect;
import io.aegistrace.policy.PolicyDefinition.Rule;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PolicyService implements PolicyEvaluator {

    private static final Pattern RULE_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final Pattern TOOL_NAME = Pattern.compile("[A-Za-z0-9_./-]{1,128}");
    private static final Pattern ARGUMENT_NAME = Pattern.compile("[A-Za-z0-9_-]{1,128}");
    private static final Set<String> ROLES = Set.of("ADMINISTRATOR", "DEVELOPER", "SECURITY_REVIEWER", "AUDITOR");
    private static final Comparator<Rule> RULE_ORDER = Comparator.comparingInt(Rule::priority).reversed()
            .thenComparingInt(rule -> switch (rule.effect()) {
                case DENY -> 0;
                case REQUIRE_APPROVAL -> 1;
                case ALLOW -> 2;
            }).thenComparing(Rule::id);

    private final JdbcTemplate jdbc;
    private final ObjectMapper yaml;

    public PolicyService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        YAMLFactory factory = new YAMLFactory();
        factory.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        this.yaml = new ObjectMapper(factory).enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    public PolicyDefinition validate(String source) {
        if (source == null || source.length() > 65_536) {
            throw new IllegalArgumentException("Policy YAML is missing or too large");
        }
        PolicyDefinition definition;
        try {
            definition = yaml.readValue(source, PolicyDefinition.class);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid policy YAML");
        }
        if (definition == null || definition.schemaVersion() != 1 || definition.rules() == null
                || definition.rules().size() > 200) {
            throw new IllegalArgumentException("Policy requires schemaVersion 1 and at most 200 rules");
        }
        Set<String> ids = new HashSet<>();
        for (Rule rule : definition.rules()) {
            if (rule == null || rule.id() == null || !RULE_ID.matcher(rule.id()).matches()
                    || !ids.add(rule.id()) || rule.effect() == null
                    || rule.priority() < -10_000 || rule.priority() > 10_000
                    || rule.tools() == null || rule.tools().isEmpty() || rule.tools().size() > 100
                    || rule.tools().stream().anyMatch(tool -> tool == null
                            || !(tool.equals("*") || TOOL_NAME.matcher(tool).matches()))
                    || rule.roles() != null && (rule.roles().isEmpty()
                            || rule.roles().stream().anyMatch(role -> role == null || !ROLES.contains(role)))
                    || rule.agents() != null && (rule.agents().isEmpty() || rule.agents().contains(null))
                    || rule.argumentEquals() != null && rule.argumentEquals().entrySet().stream().anyMatch(entry ->
                            entry.getKey() == null || !ARGUMENT_NAME.matcher(entry.getKey()).matches()
                                    || !scalar(entry.getValue()))
                    || rule.maxCallsPerRun() != null && (rule.maxCallsPerRun() < 1
                            || rule.maxCallsPerRun() > 1_000_000 || rule.effect() != Effect.ALLOW)) {
                throw new IllegalArgumentException("Invalid policy rule or duplicate rule id");
            }
        }
        return definition;
    }

    private static boolean scalar(Object value) {
        return value instanceof String || value instanceof Number || value instanceof Boolean;
    }

    @Transactional
    public int publish(AuthenticatedActor actor, UUID workspaceId, String source) {
        validate(source);
        requireWorkspace(actor.tenantId(), workspaceId);
        jdbc.update("""
                INSERT INTO aegistrace.policy_set (tenant_id, workspace_id)
                VALUES (?, ?) ON CONFLICT DO NOTHING
                """, actor.tenantId(), workspaceId);
        jdbc.queryForObject("""
                SELECT active_version FROM aegistrace.policy_set
                WHERE tenant_id = ? AND workspace_id = ? FOR UPDATE
                """, Integer.class, actor.tenantId(), workspaceId);
        int version = Objects.requireNonNull(jdbc.queryForObject("""
                SELECT COALESCE(MAX(version), 0) + 1 FROM aegistrace.policy_version
                WHERE tenant_id = ? AND workspace_id = ?
                """, Integer.class, actor.tenantId(), workspaceId));
        jdbc.update("""
                INSERT INTO aegistrace.policy_version
                    (tenant_id, workspace_id, version, source_yaml, created_by)
                VALUES (?, ?, ?, ?, ?)
                """, actor.tenantId(), workspaceId, version, source, actor.principalId());
        jdbc.update("""
                UPDATE aegistrace.policy_set SET active_version = ?
                WHERE tenant_id = ? AND workspace_id = ?
                """, version, actor.tenantId(), workspaceId);
        return version;
    }

    @Transactional
    public void activate(AuthenticatedActor actor, UUID workspaceId, int version) {
        if (jdbc.update("""
                UPDATE aegistrace.policy_set SET active_version = ?
                WHERE tenant_id = ? AND workspace_id = ?
                  AND EXISTS (SELECT 1 FROM aegistrace.policy_version
                              WHERE tenant_id = ? AND workspace_id = ? AND version = ?)
                """, version, actor.tenantId(), workspaceId,
                actor.tenantId(), workspaceId, version) != 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Policy version not found");
        }
    }

    public List<VersionInfo> versions(UUID tenantId, UUID workspaceId) {
        requireWorkspace(tenantId, workspaceId);
        return jdbc.query("""
                SELECT v.version, v.created_by, v.created_at, s.active_version
                FROM aegistrace.policy_version v
                JOIN aegistrace.policy_set s ON s.tenant_id = v.tenant_id AND s.workspace_id = v.workspace_id
                WHERE v.tenant_id = ? AND v.workspace_id = ? ORDER BY v.version
                """, (row, index) -> new VersionInfo(row.getInt("version"),
                        row.getObject("created_by", UUID.class),
                        row.getTimestamp("created_at").toInstant(),
                        row.getInt("version") == row.getInt("active_version")), tenantId, workspaceId);
    }

    public String source(UUID tenantId, UUID workspaceId, int version) {
        requireWorkspace(tenantId, workspaceId);
        return jdbc.query("""
                SELECT source_yaml FROM aegistrace.policy_version
                WHERE tenant_id = ? AND workspace_id = ? AND version = ?
                """, result -> result.next() ? result.getString(1) : null,
                tenantId, workspaceId, version);
    }

    @Override
    public PolicyDecision evaluate(AuthenticatedActor actor, String toolName, Map<String, Object> arguments) {
        ActivePolicy active = jdbc.query("""
                SELECT v.version, v.source_yaml FROM aegistrace.policy_set s
                JOIN aegistrace.policy_version v ON v.tenant_id = s.tenant_id
                  AND v.workspace_id = s.workspace_id AND v.version = s.active_version
                WHERE s.tenant_id = ? AND s.workspace_id = ?
                """, result -> result.next() ? new ActivePolicy(result.getInt(1), result.getString(2)) : null,
                actor.tenantId(), actor.workspaceId());
        if (active == null) {
            return new PolicyDecision(Effect.DENY, 0, null, "No active policy", null);
        }
        try {
            return decide(validate(active.source()), active.version(), actor, toolName, arguments);
        } catch (IllegalArgumentException exception) {
            return new PolicyDecision(Effect.DENY, active.version(), null, "Invalid active policy", null);
        }
    }

    public PolicyDecision test(String source, AuthenticatedActor actor, String toolName,
                               Map<String, Object> arguments) {
        requireWorkspace(actor.tenantId(), actor.workspaceId());
        return decide(validate(source), 0, actor, toolName, arguments);
    }

    public PolicyDecision testActive(AuthenticatedActor actor, String toolName, Map<String, Object> arguments) {
        requireWorkspace(actor.tenantId(), actor.workspaceId());
        return evaluate(actor, toolName, arguments);
    }

    private PolicyDecision decide(PolicyDefinition definition, int version, AuthenticatedActor actor,
                                  String toolName, Map<String, Object> arguments) {
        Map<String, Object> values = arguments == null ? Map.of() : arguments;
        Rule matched = definition.rules().stream().filter(rule -> matches(rule, actor, toolName, values))
                .min(RULE_ORDER).orElse(null);
        if (matched == null) {
            return new PolicyDecision(Effect.DENY, version, null, "No matching rule", null);
        }
        if (matched.maxCallsPerRun() != null) {
            return new PolicyDecision(Effect.DENY, version, matched.id(),
                    "Run budget enforcement is not available", matched.maxCallsPerRun());
        }
        String reason = switch (matched.effect()) {
            case ALLOW -> "Allowed by policy";
            case DENY -> "Denied by policy";
            case REQUIRE_APPROVAL -> "Human approval required";
        };
        return new PolicyDecision(matched.effect(), version, matched.id(), reason, null);
    }

    private boolean matches(Rule rule, AuthenticatedActor actor, String toolName, Map<String, Object> arguments) {
        if (!rule.tools().contains("*") && !rule.tools().contains(toolName)) {
            return false;
        }
        if (rule.roles() != null && !rule.roles().isEmpty() && !rule.roles().contains(actor.role())) {
            return false;
        }
        if (rule.agents() != null && !rule.agents().isEmpty()
                && (!"AGENT".equals(actor.kind()) || !rule.agents().contains(actor.principalId()))) {
            return false;
        }
        return rule.argumentEquals() == null || rule.argumentEquals().entrySet().stream().allMatch(entry ->
                arguments.containsKey(entry.getKey()) && equalValue(entry.getValue(), arguments.get(entry.getKey())));
    }

    private static boolean equalValue(Object expected, Object actual) {
        if (expected instanceof Number left && actual instanceof Number right) {
            return new BigDecimal(left.toString()).compareTo(new BigDecimal(right.toString())) == 0;
        }
        return Objects.equals(expected, actual);
    }

    private void requireWorkspace(UUID tenantId, UUID workspaceId) {
        boolean exists = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM aegistrace.workspace WHERE tenant_id = ? AND id = ?)
                """, Boolean.class, tenantId, workspaceId));
        if (!exists) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found");
        }
    }

    private record ActivePolicy(int version, String source) { }
    public record VersionInfo(int version, UUID createdBy, Instant createdAt, boolean active) { }
}
