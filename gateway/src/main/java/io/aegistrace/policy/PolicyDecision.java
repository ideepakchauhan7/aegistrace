package io.aegistrace.policy;

public record PolicyDecision(PolicyDefinition.Effect effect, int version, String ruleId,
                             String reason, Integer maxCallsPerRun) {
    public boolean permitsExecution() {
        return effect == PolicyDefinition.Effect.ALLOW;
    }
}
