package io.aegistrace.mcp;

import io.aegistrace.identity.IdentityAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/mcp/servers")
public class McpServerRegistrationController {
    private final WorkspaceDownstreamService downstream;
    private final IdentityAccess access;

    public McpServerRegistrationController(WorkspaceDownstreamService downstream, IdentityAccess access) {
        this.downstream = downstream;
        this.access = access;
    }

    @GetMapping
    public List<WorkspaceDownstreamService.ServerEndpoint> list() {
        return downstream.servers(access.current());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WorkspaceDownstreamService.ServerEndpoint register(@Valid @RequestBody Registration request) {
        return downstream.register(access.current(), request.name(), request.url());
    }

    @DeleteMapping("/{name}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable("name") String name) {
        downstream.remove(access.current(), name);
    }

    public record Registration(@NotBlank String name, @NotBlank String url) { }
}
