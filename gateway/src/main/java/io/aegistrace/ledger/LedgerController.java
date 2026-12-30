package io.aegistrace.ledger;

import io.aegistrace.identity.IdentityAccess;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ledger")
public class LedgerController {

    private final LedgerService ledger;
    private final IdentityAccess access;

    public LedgerController(LedgerService ledger, IdentityAccess access) {
        this.ledger = ledger;
        this.access = access;
    }

    @GetMapping("/verify")
    public LedgerService.Verification verify() {
        return ledger.verify(access.current());
    }

    @GetMapping("/events")
    public List<LedgerService.Event> events(@RequestParam(name = "after", defaultValue = "0") long after,
                                             @RequestParam(name = "limit", defaultValue = "100") int limit) {
        return ledger.events(access.current(), after, limit);
    }
}
