package io.aegistrace;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ArchitectureTests {

    @Test
    void applicationModulesRespectTheirBoundaries() {
        ApplicationModules.of(AegisTraceApplication.class).verify();
    }
}
