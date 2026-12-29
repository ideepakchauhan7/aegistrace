package io.aegistrace.policy;

import io.aegistrace.identity.AuthenticatedActor;
import io.aegistrace.identity.IdentityAccess;
import io.aegistrace.identity.IdentityController.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/policies")
public class PolicyController {

    private final PolicyService service;
    private final IdentityAccess access;

    public PolicyController(PolicyService service, IdentityAccess access) {
        this.service = service;
        this.access = access;
    }

    @PostMapping("/validate")
    public ValidationResult validate(@Valid @RequestBody PolicySource request) {
        return new ValidationResult(true, service.validate(request.sourceYaml()).rules().size());
    }

    @PostMapping("/test")
    public PolicyDecision test(@Valid @RequestBody TestRequest request) {
        AuthenticatedActor caller = access.current();
        AuthenticatedActor simulated = new AuthenticatedActor(caller.tenantId(), request.workspaceId(),
                request.agentId() == null ? caller.principalId() : request.agentId(), null,
                request.role().name(), request.agentId() == null ? "USER" : "AGENT", false);
        if (request.sourceYaml() != null) {
            return service.test(request.sourceYaml(), simulated, request.toolName(), request.arguments());
        }
        return service.testActive(simulated, request.toolName(), request.arguments());
    }

    @PostMapping("/workspaces/{workspaceId}/versions")
    public ResponseEntity<PublishedVersion> publish(@PathVariable("workspaceId") UUID workspaceId,
                                                     @Valid @RequestBody PolicySource request) {
        int version = service.publish(access.current(), workspaceId, request.sourceYaml());
        return ResponseEntity.status(HttpStatus.CREATED).body(new PublishedVersion(workspaceId, version));
    }

    @GetMapping("/workspaces/{workspaceId}/versions")
    public List<PolicyService.VersionInfo> versions(@PathVariable("workspaceId") UUID workspaceId) {
        return service.versions(access.current().tenantId(), workspaceId);
    }

    @GetMapping("/workspaces/{workspaceId}/versions/{version}")
    public PolicySource source(@PathVariable("workspaceId") UUID workspaceId,
                               @PathVariable("version") int version) {
        String source = service.source(access.current().tenantId(), workspaceId, version);
        if (source == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Policy version not found");
        }
        return new PolicySource(source);
    }

    @PostMapping("/workspaces/{workspaceId}/activate/{version}")
    public ResponseEntity<Void> activate(@PathVariable("workspaceId") UUID workspaceId,
                                         @PathVariable("version") int version) {
        service.activate(access.current(), workspaceId, version);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> invalidPolicy(IllegalArgumentException exception) {
        return ResponseEntity.badRequest().body(Map.of("error", exception.getMessage()));
    }

    public record PolicySource(@NotBlank String sourceYaml) { }
    public record TestRequest(@NotNull UUID workspaceId, String sourceYaml, @NotBlank String toolName,
                              Map<String, Object> arguments, @NotNull Role role, UUID agentId) { }
    public record ValidationResult(boolean valid, int ruleCount) { }
    public record PublishedVersion(UUID workspaceId, int version) { }
}
