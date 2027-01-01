package io.aegistrace.identity;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HostedAccountService {
    public static final String SESSION_ACCOUNT_ID = "aegistrace.hostedAccountId";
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
        if(Boolean.TRUE.equals(tooSoon)) throw new IllegalArgumentException("Wait one minute before requesting another code");
        String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
        jdbc.update("DELETE FROM aegistrace.hosted_email_verification WHERE email=?", email);
        jdbc.update("INSERT INTO aegistrace.hosted_email_verification(email, code_hash, expires_at) VALUES (?, ?, now() + interval '10 minutes')", email, passwords.encode(code));
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from); message.setTo(email); message.setSubject("Your AegisTrace verification code");
        message.setText("Your AegisTrace signup code is " + code + ". It expires in 10 minutes. If you did not request it, ignore this email.");
        mail.send(message);
    }

    @Transactional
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
            throw new IllegalArgumentException("Incorrect verification code");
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
        return new Account(accountId,tenantId,workspaceId,principalId,email,name);
    }

    public Account authenticate(String rawEmail, String rawPassword) {
        String email=normalize(rawEmail);
        if (email == null || rawPassword == null) return null;
        AccountPassword found=jdbc.query("SELECT id,tenant_id,workspace_id,principal_id,email,display_name,password_hash,email_verified FROM aegistrace.hosted_google_account WHERE lower(email)=?", rs -> rs.next()?new AccountPassword(map(rs),rs.getString("password_hash"),rs.getBoolean("email_verified")):null,email);
        return found != null && found.verified() && passwords.matches(rawPassword,found.hash()) ? found.account() : null;
    }
    public Account byId(UUID id) { return jdbc.query("SELECT id,tenant_id,workspace_id,principal_id,email,display_name FROM aegistrace.hosted_google_account WHERE id=? AND email_verified=TRUE", rs -> rs.next()?map(rs):null,id); }
    private static String normalize(String email) { if(email==null)return null; String value=email.trim().toLowerCase(Locale.ROOT); return value.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") && value.length()<=320 ? value : null; }
    private Account map(java.sql.ResultSet rs) throws java.sql.SQLException { return new Account(rs.getObject("id",UUID.class),rs.getObject("tenant_id",UUID.class),rs.getObject("workspace_id",UUID.class),rs.getObject("principal_id",UUID.class),rs.getString("email"),rs.getString("display_name")); }
    private record Verification(String hash, Instant expiresAt, int attempts) { }
    private record AccountPassword(Account account,String hash,boolean verified) { }
    public record Account(UUID id,UUID tenantId,UUID workspaceId,UUID principalId,String email,String displayName) {
        public AuthenticatedActor actor(){return new AuthenticatedActor(tenantId,workspaceId,principalId,null,"ADMINISTRATOR","USER",false);}
    }
}
