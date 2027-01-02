package io.aegistrace.identity;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.core.annotation.Order;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
public class IdentitySecurityConfiguration {

    @Bean
    CsrfTokenRepository browserCsrfRepository() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    PasswordEncoder hostedPasswordEncoder() { return new BCryptPasswordEncoder(12); }

    @Bean
    @Order(2)
    SecurityFilterChain securityFilterChain(HttpSecurity http, CredentialService credentials,
                                            HostedAccountService accounts,
                                            CsrfTokenRepository browserCsrfRepository,
                                            @Value("${aegistrace.bootstrap-token}") String bootstrapToken,
                                            @Value("${aegistrace.edge-token:}") String edgeToken)
            throws Exception {
        if (bootstrapToken.length() < 32) {
            throw new IllegalStateException("AEGISTRACE_BOOTSTRAP_TOKEN must contain at least 32 characters");
        }
        if (!edgeToken.isEmpty() && edgeToken.length() < 32) {
            throw new IllegalStateException("AEGISTRACE_EDGE_TOKEN must contain at least 32 characters");
        }
        http.csrf(csrf -> csrf.csrfTokenRepository(browserCsrfRepository)
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                        .sessionAuthenticationStrategy((authentication, request, response) -> { })
                        .requireCsrfProtectionMatcher(request -> {
                            String method = request.getMethod();
                            if ("GET".equals(method) || "HEAD".equals(method)
                                    || "OPTIONS".equals(method) || "TRACE".equals(method)
                                    || request.getHeader("Authorization") != null) return false;
                            HttpSession session = request.getSession(false);
                            return session != null && session.getAttribute(HostedAccountService.SESSION_ACCOUNT_ID) != null;
                        }))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                        .sessionAuthenticationStrategy((authentication, request, response) -> { }))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/api/v1/status").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/demo/sessions").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/session").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/verification-code", "/api/v1/auth/register", "/api/v1/auth/login",
                                "/api/v1/auth/password-reset-code", "/api/v1/auth/reset-password").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/tenants").hasAuthority("PLATFORM_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/me").hasAuthority("WORKSPACE_MEMBER")
                        .requestMatchers(HttpMethod.POST, "/api/v1/runs").hasAuthority("WORKSPACE_MEMBER")
                        .requestMatchers(HttpMethod.POST, "/api/v1/replays").hasAuthority("WORKSPACE_MEMBER")
                        .requestMatchers(HttpMethod.POST, "/api/v1/mcp/local/invocations", "/api/v1/mcp/local/invocations/*/complete")
                        .hasAuthority("WORKSPACE_MEMBER")
                        .requestMatchers("/api/v1/evaluations", "/api/v1/evaluations/**")
                        .hasAuthority("WORKSPACE_MEMBER")
                        .requestMatchers(HttpMethod.GET, "/api/v1/ledger/**").hasAuthority("WORKSPACE_MEMBER")
                        .requestMatchers("/api/v1/approvals", "/api/v1/approvals/**")
                        .hasAuthority("WORKSPACE_MEMBER")
                        .requestMatchers("/api/v1/**").hasAuthority("TENANT_ADMIN")
                        .requestMatchers("/mcp").hasAuthority("WORKSPACE_MEMBER")
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) -> response.sendError(401))
                        .accessDeniedHandler((request, response, exception) -> response.sendError(403)))
                .addFilterBefore(new EdgeFilter(edgeToken), UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new BearerFilter(credentials, accounts, bootstrapToken), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    static final class EdgeFilter extends OncePerRequestFilter {
        private final byte[] expected;

        EdgeFilter(String token) {
            this.expected = token.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (expected.length != 0 && !request.getRequestURI().startsWith("/actuator/health")) {
                String supplied = request.getHeader("X-AegisTrace-Edge-Token");
                if (supplied == null || !MessageDigest.isEqual(expected, supplied.getBytes(StandardCharsets.UTF_8))) {
                    response.sendError(HttpServletResponse.SC_FORBIDDEN);
                    return;
                }
            }
            chain.doFilter(request, response);
        }
    }

    private static final class BearerFilter extends OncePerRequestFilter {
        private final CredentialService credentials;
        private final HostedAccountService accounts;
        private final byte[] bootstrapToken;

        private BearerFilter(CredentialService credentials, HostedAccountService accounts,
                             String bootstrapToken) {
            this.credentials = credentials;
            this.accounts = accounts;
            this.bootstrapToken = bootstrapToken.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String authorization = request.getHeader("Authorization");
            AuthenticatedActor actor = null;
            if (authorization != null && authorization.startsWith("Bearer ") && authorization.length() > 7) {
                String token = authorization.substring(7);
                actor = MessageDigest.isEqual(bootstrapToken, token.getBytes(StandardCharsets.UTF_8))
                        ? AuthenticatedActor.platformAdministrator()
                        : credentials.authenticate(token);
            } else if (authorization == null && request.getRequestURI().startsWith("/api/v1/")) {
                HttpSession session = request.getSession(false);
                Object accountId = session == null ? null
                        : session.getAttribute(HostedAccountService.SESSION_ACCOUNT_ID);
                if (accountId instanceof UUID id) {
                    HostedAccountService.Account account = accounts.byId(id);
                    int sessionVersion = session.getAttribute(HostedAccountService.SESSION_AUTH_VERSION) instanceof Integer value
                            ? value : 0;
                    if (account != null && account.authVersion() == sessionVersion) actor = account.actor();
                }
            }
            if (actor != null) {
                var authorities = actor.platform()
                        ? List.of(new SimpleGrantedAuthority("PLATFORM_ADMIN"))
                        : List.of(new SimpleGrantedAuthority("WORKSPACE_MEMBER"),
                                new SimpleGrantedAuthority("ROLE_" + actor.role()),
                                new SimpleGrantedAuthority("ADMINISTRATOR".equals(actor.role())
                                        ? "TENANT_ADMIN" : "TENANT_MEMBER"));
                SecurityContextHolder.getContext().setAuthentication(
                        new UsernamePasswordAuthenticationToken(actor, null, authorities));
            }
            chain.doFilter(request, response);
        }
    }
}
