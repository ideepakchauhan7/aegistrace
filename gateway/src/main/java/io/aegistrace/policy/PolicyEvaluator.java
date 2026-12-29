package io.aegistrace.policy;

import io.aegistrace.identity.AuthenticatedActor;
import java.util.Map;

public interface PolicyEvaluator {
    PolicyDecision evaluate(AuthenticatedActor actor, String toolName, Map<String, Object> arguments);
}
