package io.aegistrace.mcp;

import io.aegistrace.identity.IdentityAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/mcp/downstream")
public class WorkspaceDownstreamController {
    private final WorkspaceDownstreamService service;
    private final IdentityAccess access;

    public WorkspaceDownstreamController(WorkspaceDownstreamService service, IdentityAccess access) {
        this.service = service;
        this.access = access;
    }

    @GetMapping
    public Map<String, String> current() {
        return Map.of("url", service.endpoint(access.current()));
    }

    @PutMapping
    public Map<String, String> configure(@Valid @RequestBody EndpointRequest request) {
        return Map.of("url", service.configure(access.current(), request.url()));
    }

    public record EndpointRequest(@NotBlank String url) { }
}
