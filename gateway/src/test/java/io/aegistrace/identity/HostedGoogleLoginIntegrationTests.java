package io.aegistrace.identity;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.mail.javamail.JavaMailSender;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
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
}
