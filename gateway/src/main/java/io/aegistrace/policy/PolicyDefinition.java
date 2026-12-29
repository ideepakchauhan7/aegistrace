package io.aegistrace.policy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record PolicyDefinition(int schemaVersion, List<Rule> rules) {

    public enum Effect { ALLOW, DENY, REQUIRE_APPROVAL }

    public record Rule(String id, int priority, Effect effect, List<String> tools,
                       List<String> roles, List<UUID> agents, Map<String, Object> argumentEquals,
                       Integer maxCallsPerRun) { }
}
