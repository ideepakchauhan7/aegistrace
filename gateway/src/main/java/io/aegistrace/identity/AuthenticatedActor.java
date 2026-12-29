package io.aegistrace.identity;

import java.util.UUID;

public record AuthenticatedActor(UUID tenantId, UUID workspaceId, UUID principalId,
                                 UUID credentialId, String role, String kind, boolean platform) {

    public static AuthenticatedActor platformAdministrator() {
        return new AuthenticatedActor(null, null, null, null, "PLATFORM_ADMIN", "PLATFORM", true);
    }

    public boolean canExecuteTools() {
        return !platform && ("ADMINISTRATOR".equals(role) || "DEVELOPER".equals(role));
    }
}
