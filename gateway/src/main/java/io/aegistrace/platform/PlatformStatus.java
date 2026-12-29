package io.aegistrace.platform;

import java.time.Instant;

public record PlatformStatus(String service, String status, Instant checkedAt) {
}
