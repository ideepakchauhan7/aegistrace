package io.aegistrace.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class HostedEmailLoginIntegrationTests {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.7-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("aegistrace.bootstrap-token", () -> "test-bootstrap-token-at-least-32-characters");
        registry.add("aegistrace.mail.from", () -> "test@example.test");
    }

    @Autowired HostedAccountService accounts;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @MockitoBean JavaMailSender mail;

    @Test
    void signupRequiresVerificationCodeAndCreatesPrivateWorkspace() throws Exception {
        accounts.sendVerificationCode("one@example.test");
        var captor=org.mockito.ArgumentCaptor.forClass(org.springframework.mail.SimpleMailMessage.class);
        org.mockito.Mockito.verify(mail).send(captor.capture());
        String code=captor.getValue().getText().replaceAll("(?s).*?(\\d{6}).*", "$1");
        var account=accounts.register("one@example.test","One User","strong-password-123",code);
        assertThat(account.workspaceId()).isNotNull();
        assertThat(accounts.authenticate("one@example.test","strong-password-123").id()).isEqualTo(account.id());
        assertThat(accounts.authenticate("one@example.test","incorrect-password")).isNull();
    }

    @Test
    void wrongSignupCodesPersistAndLockTheCodeAfterFiveAttempts() {
        String email = "code-limit@example.test";
        accounts.sendVerificationCode(email);
        var captor = org.mockito.ArgumentCaptor.forClass(org.springframework.mail.SimpleMailMessage.class);
        org.mockito.Mockito.verify(mail).send(captor.capture());
        String code = captor.getValue().getText().replaceAll("(?s).*?(\\d{6}).*", "$1");
        String wrongCode = code.equals("000000") ? "111111" : "000000";

        for (int attempt = 1; attempt <= 5; attempt++) {
            assertThatThrownBy(() -> accounts.register(email, "Code Limit", "strong-password-123", wrongCode))
                    .isInstanceOf(HostedAccountService.IncorrectVerificationCode.class);
            assertThat(jdbc.queryForObject(
                    "SELECT attempts FROM aegistrace.hosted_email_verification WHERE email=?",
                    Integer.class, email)).isEqualTo(attempt);
        }
        assertThatThrownBy(() -> accounts.register(email, "Code Limit", "strong-password-123", code))
                .hasMessageContaining("Code expired or invalid");
    }

    @Test
    void failedLoginsLockForFifteenMinutesAndPasswordResetRestoresAccess() {
        String email = "reset@example.test";
        String originalPassword = "strong-password-123";
        accounts.sendVerificationCode(email);
        var captor = org.mockito.ArgumentCaptor.forClass(org.springframework.mail.SimpleMailMessage.class);
        org.mockito.Mockito.verify(mail).send(captor.capture());
        String signupCode = captor.getValue().getText().replaceAll("(?s).*?(\\d{6}).*", "$1");
        var account = accounts.register(email, "Reset User", originalPassword, signupCode);
        assertThat(accounts.byId(account.id()).authVersion()).isZero();

        for (int attempt = 1; attempt <= 5; attempt++) {
            assertThat(accounts.authenticate(email, "incorrect-password")).isNull();
        }
        assertThat(accounts.authenticate(email, originalPassword)).isNull();
        assertThat(jdbc.queryForObject(
                "SELECT attempts FROM aegistrace.hosted_login_attempt WHERE email=?",
                Integer.class, email)).isEqualTo(5);

        accounts.sendPasswordResetCode(email);
        org.mockito.Mockito.verify(mail, org.mockito.Mockito.times(2)).send(captor.capture());
        String resetCode = captor.getAllValues().getLast().getText().replaceAll("(?s).*?(\\d{6}).*", "$1");
        String wrongCode = resetCode.equals("000000") ? "111111" : "000000";
        assertThatThrownBy(() -> accounts.resetPassword(email, wrongCode, "new-strong-password-456"))
                .isInstanceOf(HostedAccountService.IncorrectVerificationCode.class);
        assertThat(jdbc.queryForObject(
                "SELECT attempts FROM aegistrace.hosted_password_reset WHERE email=?",
                Integer.class, email)).isEqualTo(1);

        accounts.resetPassword(email, resetCode, "new-strong-password-456");
        assertThat(accounts.byId(account.id()).authVersion()).isEqualTo(1);
        assertThat(accounts.authenticate(email, originalPassword)).isNull();
        assertThat(accounts.authenticate(email, "new-strong-password-456")).isNotNull();
    }

    @Test
    void resetEndpointsArePublicAndDoNotRevealWhetherAnAccountExists() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/v1/auth/password-reset-code")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"missing@example.test\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isAccepted())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.message")
                        .value("If this address can reset its password, a code was sent."));
        org.mockito.Mockito.verifyNoInteractions(mail);
    }

    @Test
    void passwordResetInvalidatesEarlierBrowserSession() throws Exception {
        String email = "session-reset@example.test";
        accounts.sendVerificationCode(email);
        var captor = org.mockito.ArgumentCaptor.forClass(org.springframework.mail.SimpleMailMessage.class);
        org.mockito.Mockito.verify(mail).send(captor.capture());
        String signupCode = captor.getValue().getText().replaceAll("(?s).*?(\\d{6}).*", "$1");
        accounts.register(email, "Session User", "strong-password-123", signupCode);

        var login = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"session-reset@example.test\",\"password\":\"strong-password-123\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn();
        var sessionCookie = login.getResponse().getCookie("SESSION");
        assertThat(sessionCookie).isNotNull();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/auth/session").cookie(sessionCookie))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.authenticated").value(true));

        accounts.sendPasswordResetCode(email);
        org.mockito.Mockito.verify(mail, org.mockito.Mockito.times(2)).send(captor.capture());
        String resetCode = captor.getAllValues().getLast().getText().replaceAll("(?s).*?(\\d{6}).*", "$1");
        accounts.resetPassword(email, resetCode, "new-strong-password-456");

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/auth/session").cookie(sessionCookie))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.authenticated").value(false));
    }
}
