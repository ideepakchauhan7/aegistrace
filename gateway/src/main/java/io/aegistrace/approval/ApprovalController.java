package io.aegistrace.approval;

import io.aegistrace.identity.IdentityAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/approvals")
public class ApprovalController {

    private final ApprovalService approvals;
    private final IdentityAccess access;

    public ApprovalController(ApprovalService approvals, IdentityAccess access) {
        this.approvals = approvals;
        this.access = access;
    }

    @GetMapping
    public List<ApprovalService.Approval> list() {
        return approvals.list(access.current());
    }

    @GetMapping("/{id}")
    public ApprovalService.Approval get(@PathVariable("id") UUID id) {
        return approvals.get(access.current(), id);
    }

    @PostMapping("/{id}/decisions")
    public ApprovalService.Approval decide(@PathVariable("id") UUID id,
                                           @Valid @RequestBody DecisionRequest request) {
        return approvals.decide(access.current(), id, request.decision());
    }

    public record DecisionRequest(@NotNull ApprovalService.Decision decision) { }
}
