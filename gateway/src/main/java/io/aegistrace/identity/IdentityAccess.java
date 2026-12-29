package io.aegistrace.identity;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class IdentityAccess {

    public AuthenticatedActor current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedActor actor)) {
            throw new AccessDeniedException("Authentication required");
        }
        return actor;
    }

    public void requireToolExecution() {
        if (!current().canExecuteTools()) {
            throw new AccessDeniedException("Tool execution is not permitted");
        }
    }
}
