package io.aegistrace.execution;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("aegistrace.execution")
public record ExecutionProperties(int maxCallsPerMinute, int maxConcurrentCalls, int maxActiveRuns,
                                  int maxCallsPerRun, Duration maxRunDuration, Duration maxCallDuration,
                                  int maxArgumentBytes, int maxResponseBytes) {
    public ExecutionProperties {
        if (maxCallsPerMinute < 1 || maxConcurrentCalls < 1 || maxActiveRuns < 1 || maxCallsPerRun < 1
                || maxArgumentBytes < 1 || maxResponseBytes < 1 || maxRunDuration == null
                || maxRunDuration.isNegative() || maxRunDuration.isZero() || maxCallDuration == null
                || maxCallDuration.isNegative() || maxCallDuration.isZero()
                || maxRunDuration.compareTo(Duration.ofHours(24)) > 0
                || maxCallDuration.compareTo(Duration.ofHours(1)) > 0) {
            throw new IllegalArgumentException("Execution limits must be positive and durations must be bounded");
        }
    }
}
