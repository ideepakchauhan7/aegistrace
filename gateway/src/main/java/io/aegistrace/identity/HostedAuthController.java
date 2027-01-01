package io.aegistrace.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.web.csrf.CsrfToken;

@RestController
@RequestMapping("/api/v1/auth")
public class HostedAuthController {
    private final HostedGoogleAccountService accounts;
    private final boolean googleEnabled;

    public HostedAuthController(HostedGoogleAccountService accounts,
                                @Value("${aegistrace.login.google.enabled:false}") boolean googleEnabled) {
        this.accounts = accounts;
        this.googleEnabled = googleEnabled;
    }

    @GetMapping("/session")
    public Session session(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Object accountId = session == null ? null
                : session.getAttribute(HostedGoogleAccountService.SESSION_ACCOUNT_ID);
        if (!(accountId instanceof UUID id)) return new Session(false, googleEnabled, null, null, null, null);
        var account = accounts.byId(id);
        if (account == null) return new Session(false, googleEnabled, null, null, null, null);
        CsrfToken csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        return new Session(true, googleEnabled, account.email(), account.displayName(),
                account.workspaceId(), csrf == null ? null : csrf.getToken());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
    }

    public record Session(boolean authenticated, boolean googleEnabled, String email,
                          String displayName, UUID workspaceId, String csrfToken) { }
}
