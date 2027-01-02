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
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

@RestController
@RequestMapping("/api/v1/auth")
public class HostedAuthController {
    private final HostedAccountService accounts;

    public HostedAuthController(HostedAccountService accounts) {
        this.accounts = accounts;
    }

    @GetMapping("/session")
    public Session session(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Object accountId = session == null ? null
                : session.getAttribute(HostedAccountService.SESSION_ACCOUNT_ID);
        if (!(accountId instanceof UUID id)) return new Session(false, true, null, null, null, null);
        var account = accounts.byId(id);
        int sessionVersion = session.getAttribute(HostedAccountService.SESSION_AUTH_VERSION) instanceof Integer value
                ? value : 0;
        if (account == null || account.authVersion() != sessionVersion) {
            session.invalidate();
            return new Session(false, true, null, null, null, null);
        }
        CsrfToken csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        return new Session(true, true, account.email(), account.displayName(),
                account.workspaceId(), csrf == null ? null : csrf.getToken());
    }

    @PostMapping("/verification-code")
    public ResponseEntity<?> sendCode(@Valid @RequestBody VerificationRequest body) {
        try { accounts.sendVerificationCode(body.email()); }
        catch (IllegalArgumentException exception) { return ResponseEntity.badRequest().body(java.util.Map.of("error",exception.getMessage())); }
        return ResponseEntity.accepted().body(java.util.Map.of("message", "If this address can sign up, a code was sent."));
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(@Valid @RequestBody RegisterRequest body, HttpServletRequest request) {
        final HostedAccountService.Account account;
        try { account=accounts.register(body.email(),body.name(),body.password(),body.code()); }
        catch (IllegalArgumentException exception) { return ResponseEntity.badRequest().body(java.util.Map.of("error",exception.getMessage())); }
        HttpSession session = request.getSession(true);
        request.changeSessionId();
        session.setAttribute(HostedAccountService.SESSION_ACCOUNT_ID, account.id());
        session.setAttribute(HostedAccountService.SESSION_AUTH_VERSION, account.authVersion());
        return ResponseEntity.status(HttpStatus.CREATED).body(new Session(true,true,account.email(),account.displayName(),account.workspaceId(),null));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        var account=accounts.authenticate(body.email(),body.password());
        if(account==null)return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(java.util.Map.of("error","Email or password is incorrect"));
        HttpSession session = request.getSession(true);
        request.changeSessionId();
        session.setAttribute(HostedAccountService.SESSION_ACCOUNT_ID, account.id());
        session.setAttribute(HostedAccountService.SESSION_AUTH_VERSION, account.authVersion());
        return ResponseEntity.ok(new Session(true,true,account.email(),account.displayName(),account.workspaceId(),null));
    }

    @PostMapping("/password-reset-code")
    public ResponseEntity<?> sendPasswordResetCode(@Valid @RequestBody VerificationRequest body) {
        accounts.sendPasswordResetCode(body.email());
        return ResponseEntity.accepted().body(java.util.Map.of(
                "message", "If this address can reset its password, a code was sent."));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<?> resetPassword(@Valid @RequestBody ResetPasswordRequest body) {
        try {
            accounts.resetPassword(body.email(), body.code(), body.password());
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(java.util.Map.of("error", exception.getMessage()));
        }
        return ResponseEntity.ok(java.util.Map.of("message", "Password updated. Sign in with your new password."));
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
    }

    public record Session(boolean authenticated, boolean googleEnabled, String email,
                          String displayName, UUID workspaceId, String csrfToken) { }
    public record VerificationRequest(@NotBlank @Email String email) { }
    public record RegisterRequest(@NotBlank @Email String email,@NotBlank String name,@NotBlank String password,@NotBlank String code) { }
    public record LoginRequest(@NotBlank @Email String email,@NotBlank String password) { }

    public record ResetPasswordRequest(@NotBlank @Email String email, @NotBlank String code,
                                       @NotBlank String password) { }
}
