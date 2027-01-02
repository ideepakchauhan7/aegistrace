package io.aegistrace.identity;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HostedAccountService {
    public static final String SESSION_ACCOUNT_ID = "aegistrace.hostedAccountId";
    public static final String SESSION_AUTH_VERSION = "aegistrace.hostedAuthVersion";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final JavaMailSender mail;
    private final String from;

    public HostedAccountService(JdbcTemplate jdbc, PasswordEncoder passwords, JavaMailSender mail,
                                @org.springframework.beans.factory.annotation.Value("${aegistrace.mail.from}") String from) {
        this.jdbc = jdbc; this.passwords = passwords; this.mail = mail; this.from = from;
    }

    @Transactional
    public void sendVerificationCode(String rawEmail) {
        String email = normalize(rawEmail);
        if (email == null) throw new IllegalArgumentException("Enter a valid email address");
        Boolean exists = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM aegistrace.hosted_google_account WHERE lower(email)=?)", Boolean.class, email);
        if (Boolean.TRUE.equals(exists)) return;
        Boolean tooSoon=jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM aegistrace.hosted_email_verification WHERE email=? AND created_at > now() - interval '60 seconds')",Boolean.class,email);
        if(Boolean.TRUE.equals(tooSoon)) return;
        String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
        jdbc.update("DELETE FROM aegistrace.hosted_email_verification WHERE email=?", email);
        jdbc.update("INSERT INTO aegistrace.hosted_email_verification(email, code_hash, expires_at) VALUES (?, ?, now() + interval '10 minutes')", email, passwords.encode(code));
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from); message.setTo(email); message.setSubject("Your AegisTrace verification code");
        message.setText("Your AegisTrace signup code is " + code + ". It expires in 10 minutes. If you did not request it, ignore this email.");
        mail.send(message);
    }

    @Transactional(noRollbackFor = IncorrectVerificationCode.class)
    public Account register(String rawEmail, String rawName, String rawPassword, String code) {
        String email = normalize(rawEmail);
        if (email == null || rawPassword == null || rawPassword.length() < 12 || rawPassword.length() > 72)
            throw new IllegalArgumentException("Use a valid email and a password between 12 and 72 characters");
        if (rawName == null || rawName.isBlank() || rawName.length() > 160 || code == null || !code.matches("\\d{6}"))
            throw new IllegalArgumentException("Name and six-digit email code are required");
        var verification = jdbc.query("SELECT code_hash, expires_at, attempts FROM aegistrace.hosted_email_verification WHERE email=? FOR UPDATE",
                rs -> rs.next() ? new Verification(rs.getString(1), rs.getTimestamp(2).toInstant(), rs.getInt(3)) : null, email);
        if (verification == null || verification.expiresAt().isBefore(Instant.now()) || verification.attempts() >= 5)
            throw new IllegalArgumentException("Code expired or invalid. Request a new code.");
        if (!passwords.matches(code, verification.hash())) {
            jdbc.update("UPDATE aegistrace.hosted_email_verification SET attempts=attempts+1 WHERE email=?", email);
            throw new IncorrectVerificationCode();
        }
        Boolean exists = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM aegistrace.hosted_google_account WHERE lower(email)=?)", Boolean.class, email);
        if (Boolean.TRUE.equals(exists)) throw new IllegalArgumentException("An account already exists for this email");
        UUID accountId=UUID.randomUUID(), tenantId=UUID.randomUUID(), workspaceId=UUID.randomUUID(), principalId=UUID.randomUUID();
        String name=rawName.trim();
        jdbc.update("INSERT INTO aegistrace.tenant(id,slug,name) VALUES(?,?,?)", tenantId,"personal-"+tenantId.toString().replace("-",""),name);
        jdbc.update("INSERT INTO aegistrace.workspace(id,tenant_id,slug,name) VALUES(?,?,'default','Private workspace')",workspaceId,tenantId);
        jdbc.update("INSERT INTO aegistrace.principal(id,tenant_id,name,kind) VALUES(?,?,?,'USER')",principalId,tenantId,name);
        jdbc.update("INSERT INTO aegistrace.workspace_membership(tenant_id,principal_id,workspace_id,role) VALUES(?,?,?,'ADMINISTRATOR')",tenantId,principalId,workspaceId);
        jdbc.update("INSERT INTO aegistrace.hosted_google_account(id,google_subject,tenant_id,workspace_id,principal_id,email,display_name,password_hash,email_verified) VALUES(?,NULL,?,?,?,?,?,?,TRUE)",accountId,tenantId,workspaceId,principalId,email,name,passwords.encode(rawPassword));
        jdbc.update("DELETE FROM aegistrace.hosted_email_verification WHERE email=?", email);
        return new Account(accountId,tenantId,workspaceId,principalId,email,name,0);
    }

    @Transactional
    public Account authenticate(String rawEmail, String rawPassword) {
        String email = normalize(rawEmail);
        if (email == null || rawPassword == null) return null;

        jdbc.update("INSERT INTO aegistrace.hosted_login_attempt(email) VALUES (?) ON CONFLICT DO NOTHING", email);
        LoginAttempt attempt = jdbc.query(
                "SELECT attempts, window_started_at FROM aegistrace.hosted_login_attempt WHERE email=? FOR UPDATE",
                rs -> rs.next() ? new LoginAttempt(rs.getInt(1), rs.getTimestamp(2).toInstant()) : null, email);
        if (attempt == null) throw new IllegalStateException("Login attempt record is missing");
        if (attempt.windowStartedAt().plus(Duration.ofMinutes(15)).isBefore(Instant.now())) {
            jdbc.update("UPDATE aegistrace.hosted_login_attempt SET attempts=0, window_started_at=now() WHERE email=?", email);
            attempt = new LoginAttempt(0, Instant.now());
        }
        if (attempt.attempts() >= 5) return null;

        AccountPassword found = jdbc.query(
                "SELECT id,tenant_id,workspace_id,principal_id,email,display_name,password_hash,email_verified,auth_version "
                        + "FROM aegistrace.hosted_google_account WHERE lower(email)=?",
                rs -> rs.next() ? new AccountPassword(map(rs), rs.getString("password_hash"),
                        rs.getBoolean("email_verified")) : null, email);
        if (found != null && found.verified() && found.hash() != null
                && passwords.matches(rawPassword, found.hash())) {
            jdbc.update("DELETE FROM aegistrace.hosted_login_attempt WHERE email=?", email);
            return found.account();
        }
        jdbc.update("UPDATE aegistrace.hosted_login_attempt SET attempts=attempts+1 WHERE email=?", email);
        return null;
    }

    @Transactional
    public void sendPasswordResetCode(String rawEmail) {
        String email = normalize(rawEmail);
        if (email == null) throw new IllegalArgumentException("Enter a valid email address");
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM aegistrace.hosted_google_account WHERE lower(email)=? "
                        + "AND password_hash IS NOT NULL AND email_verified=TRUE)", Boolean.class, email);
        if (!Boolean.TRUE.equals(exists)) return;
        Boolean tooSoon = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM aegistrace.hosted_password_reset WHERE email=? "
                        + "AND created_at > now() - interval '60 seconds')", Boolean.class, email);
        if (Boolean.TRUE.equals(tooSoon)) return;
        String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
        jdbc.update("DELETE FROM aegistrace.hosted_password_reset WHERE email=?", email);
        jdbc.update("INSERT INTO aegistrace.hosted_password_reset(email, code_hash, expires_at) "
                + "VALUES (?, ?, now() + interval '10 minutes')", email, passwords.encode(code));
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(email);
        message.setSubject("Reset your AegisTrace password");
        message.setText("Your AegisTrace password reset code is " + code
                + ". It expires in 10 minutes. If you did not request it, ignore this email.");
        mail.send(message);
    }

    @Transactional(noRollbackFor = IncorrectVerificationCode.class)
    public void resetPassword(String rawEmail, String code, String newPassword) {
        String email = normalize(rawEmail);
        if (email == null || newPassword == null || newPassword.length() < 12
                || newPassword.length() > 72 || code == null || !code.matches("\\d{6}")) {
            throw new IllegalArgumentException("Use a valid email, six-digit code, and a password between 12 and 72 characters");
        }
        Verification reset = jdbc.query(
                "SELECT code_hash, expires_at, attempts FROM aegistrace.hosted_password_reset WHERE email=? FOR UPDATE",
                rs -> rs.next() ? new Verification(rs.getString(1), rs.getTimestamp(2).toInstant(), rs.getInt(3)) : null,
                email);
        if (reset == null || reset.expiresAt().isBefore(Instant.now()) || reset.attempts() >= 5) {
            throw new IllegalArgumentException("Code expired or invalid. Request a new code.");
        }
        if (!passwords.matches(code, reset.hash())) {
            jdbc.update("UPDATE aegistrace.hosted_password_reset SET attempts=attempts+1 WHERE email=?", email);
            throw new IncorrectVerificationCode();
        }
        int updated = jdbc.update("UPDATE aegistrace.hosted_google_account SET password_hash=?, auth_version=auth_version+1 "
                + "WHERE lower(email)=? AND password_hash IS NOT NULL AND email_verified=TRUE",
                passwords.encode(newPassword), email);
        if (updated != 1) throw new IllegalArgumentException("Code expired or invalid. Request a new code.");
        jdbc.update("DELETE FROM aegistrace.hosted_password_reset WHERE email=?", email);
        jdbc.update("DELETE FROM aegistrace.hosted_login_attempt WHERE email=?", email);
    }

    @Scheduled(fixedDelay = 3_600_000)
    public void removeExpiredAuthAttempts() {
        jdbc.update("DELETE FROM aegistrace.hosted_login_attempt "
                + "WHERE window_started_at < now() - interval '1 day'");
        jdbc.update("DELETE FROM aegistrace.hosted_email_verification "
                + "WHERE expires_at < now() - interval '1 day'");
        jdbc.update("DELETE FROM aegistrace.hosted_password_reset "
                + "WHERE expires_at < now() - interval '1 day'");
    }
    public Account byId(UUID id) { return jdbc.query("SELECT id,tenant_id,workspace_id,principal_id,email,display_name,auth_version FROM aegistrace.hosted_google_account WHERE id=? AND email_verified=TRUE", rs -> rs.next()?map(rs):null,id); }
    private static String normalize(String email) { if(email==null)return null; String value=email.trim().toLowerCase(Locale.ROOT); return value.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") && value.length()<=320 ? value : null; }
    private Account map(java.sql.ResultSet rs) throws java.sql.SQLException { return new Account(rs.getObject("id",UUID.class),rs.getObject("tenant_id",UUID.class),rs.getObject("workspace_id",UUID.class),rs.getObject("principal_id",UUID.class),rs.getString("email"),rs.getString("display_name"),rs.getInt("auth_version")); }
    public static final class IncorrectVerificationCode extends IllegalArgumentException {
        public IncorrectVerificationCode() { super("Incorrect verification code"); }
    }

    private record LoginAttempt(int attempts, Instant windowStartedAt) { }

    private record Verification(String hash, Instant expiresAt, int attempts) { }
    private record AccountPassword(Account account,String hash,boolean verified) { }
    public record Account(UUID id,UUID tenantId,UUID workspaceId,UUID principalId,String email,String displayName,int authVersion) {
        public AuthenticatedActor actor(){return new AuthenticatedActor(tenantId,workspaceId,principalId,null,"ADMINISTRATOR","USER",false);}
    }
}
