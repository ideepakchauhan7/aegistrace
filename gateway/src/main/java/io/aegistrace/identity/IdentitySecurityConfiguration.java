package io.aegistrace.identity;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
public class IdentitySecurityConfiguration {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, CredentialService credentials,
                                            @Value("${aegistrace.bootstrap-token}") String bootstrapToken,
                                            @Value("${aegistrace.edge-token:}") String edgeToken)
            throws Exception {
        if (bootstrapToken.length() < 32) {
            throw new IllegalStateException("AEGISTRACE_BOOTSTRAP_TOKEN must contain at least 32 characters");
        }
        if (!edgeToken.isEmpty() && edgeToken.length() < 32) {
            throw new IllegalStateException("AEGISTRACE_EDGE_TOKEN must contain at least 32 characters");
        }
        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/api/v1/status").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/demo/sessions").permitAll()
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
                .addFilterBefore(new BearerFilter(credentials, bootstrapToken), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private static final class EdgeFilter extends OncePerRequestFilter {
        private final byte[] expected;

        private EdgeFilter(String token) {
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
        private final byte[] bootstrapToken;

        private BearerFilter(CredentialService credentials, String bootstrapToken) {
            this.credentials = credentials;
            this.bootstrapToken = bootstrapToken.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String authorization = request.getHeader("Authorization");
            if (authorization != null && authorization.startsWith("Bearer ") && authorization.length() > 7) {
                String token = authorization.substring(7);
                AuthenticatedActor actor = MessageDigest.isEqual(bootstrapToken, token.getBytes(StandardCharsets.UTF_8))
                        ? AuthenticatedActor.platformAdministrator()
                        : credentials.authenticate(token);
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
            }
            chain.doFilter(request, response);
        }
    }
}
