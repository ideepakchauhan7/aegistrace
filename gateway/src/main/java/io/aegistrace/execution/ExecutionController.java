package io.aegistrace.execution;

import io.aegistrace.identity.IdentityAccess;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/runs")
public class ExecutionController {

    private final ExecutionService execution;
    private final IdentityAccess access;

    public ExecutionController(ExecutionService execution, IdentityAccess access) {
        this.execution = execution;
        this.access = access;
    }

    @PostMapping
    public ResponseEntity<ExecutionService.RunInfo> start() {
        access.requireToolExecution();
        return ResponseEntity.status(HttpStatus.CREATED).body(execution.startRun(access.current()));
    }

    @ExceptionHandler(ExecutionService.Rejected.class)
    public ResponseEntity<String> rejected(ExecutionService.Rejected exception) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(exception.getMessage());
    }
}
