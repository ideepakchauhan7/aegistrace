package io.aegistrace.identity;

import jakarta.servlet.http.HttpSession;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

@Configuration
@ConditionalOnProperty(name = "aegistrace.login.google.enabled", havingValue = "true")
public class HostedGoogleLoginConfiguration {
    private final String publicUrl;
    private final String clientId;
    private final String clientSecret;
    private final String edgeToken;

    public HostedGoogleLoginConfiguration(@Value("${AEGISTRACE_PUBLIC_URL:}") String publicUrl,
                                          @Value("${AEGISTRACE_GOOGLE_CLIENT_ID:}") String clientId,
                                          @Value("${AEGISTRACE_GOOGLE_CLIENT_SECRET:}") String clientSecret,
                                          @Value("${aegistrace.edge-token:}") String edgeToken) {
        if (clientId.isBlank() || clientSecret.isBlank() || publicUrl.isBlank()) {
            throw new IllegalStateException("Google login requires AEGISTRACE_PUBLIC_URL, AEGISTRACE_GOOGLE_CLIENT_ID and AEGISTRACE_GOOGLE_CLIENT_SECRET");
        }
        URI origin = URI.create(publicUrl);
        if (origin.getUserInfo() != null || origin.getQuery() != null || origin.getFragment() != null
                || (origin.getPath() != null && !origin.getPath().isEmpty() && !"/".equals(origin.getPath()))
                || !("https".equals(origin.getScheme()) || ("http".equals(origin.getScheme())
                    && ("localhost".equals(origin.getHost()) || "127.0.0.1".equals(origin.getHost()))))) {
            throw new IllegalStateException("AEGISTRACE_PUBLIC_URL must be an HTTPS origin or local HTTP origin");
        }
        this.publicUrl = publicUrl.endsWith("/") ? publicUrl.substring(0, publicUrl.length() - 1) : publicUrl;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.edgeToken = edgeToken;
    }

    @Bean
    CookieSerializer hostedSessionCookieSerializer() {
        var cookies = new DefaultCookieSerializer();
        cookies.setCookieName("AEGISTRACE_SESSION");
        cookies.setCookiePath("/");
        cookies.setUseHttpOnlyCookie(true);
        cookies.setSameSite("Lax");
        cookies.setUseSecureCookie(publicUrl.startsWith("https://"));
        return cookies;
    }

    @Bean
    ClientRegistrationRepository googleClientRegistrationRepository() {
        var google = CommonOAuth2Provider.GOOGLE.getBuilder("google")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .scope("openid", "profile", "email")
                .redirectUri(publicUrl + "/login/oauth2/code/google")
                .build();
        return new InMemoryClientRegistrationRepository(google);
    }

    @Bean
    @Order(1)
    SecurityFilterChain googleLoginSecurityFilterChain(HttpSecurity http,
            HostedGoogleAccountService accounts, CsrfTokenRepository browserCsrfRepository)
            throws Exception {
        http.securityMatcher("/oauth2/**", "/login/oauth2/**", "/api/v1/auth/**")
                .csrf(csrf -> csrf.csrfTokenRepository(browserCsrfRepository)
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/oauth2/**", "/login/oauth2/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/session").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/logout").permitAll()
                        .anyRequest().denyAll())
                .oauth2Login(oauth -> oauth
                        .successHandler((request, response, authentication) -> {
                            if (!(authentication.getPrincipal() instanceof OidcUser user)
                                    || !Boolean.TRUE.equals(user.getEmailVerified())) {
                                response.sendRedirect(publicUrl + "/?login=failed#login");
                                return;
                            }
                            var account = accounts.findOrCreate(user.getSubject(), user.getEmail(),
                                    user.getFullName());
                            HttpSession session = request.getSession(true);
                            session.setAttribute(HostedGoogleAccountService.SESSION_ACCOUNT_ID, account.id());
                            response.sendRedirect(publicUrl + "/#console");
                        })
                        .failureHandler((request, response, exception) ->
                                response.sendRedirect(publicUrl + "/?login=failed#login")))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) -> response.sendError(401))
                        .accessDeniedHandler((request, response, exception) -> response.sendError(403)))
                .addFilterBefore(new IdentitySecurityConfiguration.EdgeFilter(edgeToken),
                        UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
