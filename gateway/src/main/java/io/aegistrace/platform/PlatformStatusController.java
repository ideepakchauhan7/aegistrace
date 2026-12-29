package io.aegistrace.platform;

import java.time.Instant;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/status")
class PlatformStatusController {

    @GetMapping
    PlatformStatus status() {
        return new PlatformStatus("aegistrace-gateway", "UP", Instant.now());
    }
}
