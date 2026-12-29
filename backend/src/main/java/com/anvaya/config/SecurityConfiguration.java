package com.anvaya.config;

import com.anvaya.config.http.Problems;
import com.anvaya.security.AuthRequestFilter;
import com.anvaya.security.GuestSessionFilter;
import com.anvaya.security.RateLimits;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.web.csrf.*;
import org.springframework.security.web.authentication.session.*;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.boot.actuate.autoconfigure.security.servlet.EndpointRequest;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.metrics.MetricsEndpoint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {
    @Bean
    HttpSessionCsrfTokenRepository csrfTokens() { return new HttpSessionCsrfTokenRepository(); }

    @Bean
    HttpSessionSecurityContextRepository securityContexts() {
        var repository = new HttpSessionSecurityContextRepository();
        repository.setDisableUrlRewriting(true);
        return repository;
    }

    @Bean
    AuthenticationManager authenticationManager(AuthenticationProvider identityProvider) {
        return new ProviderManager(identityProvider);
    }

    @Bean
    SessionAuthenticationStrategy sessionAuthenticationStrategy(HttpSessionCsrfTokenRepository csrfTokens) {
        return new CompositeSessionAuthenticationStrategy(List.of(new ChangeSessionIdAuthenticationStrategy(),
                new CsrfAuthenticationStrategy(csrfTokens)));
    }

    @Bean
    @org.springframework.core.annotation.Order(1)
    SecurityFilterChain guestSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
                .securityMatcher(GuestSessionFilter::matches)
                .addFilterBefore(new GuestSessionFilter(),
                        org.springframework.security.web.context.SecurityContextHolderFilter.class)
                .sessionManagement(session -> session.sessionCreationPolicy(
                        org.springframework.security.config.http.SessionCreationPolicy.STATELESS))
                .securityContext(context -> context.securityContextRepository(
                        new org.springframework.security.web.context.NullSecurityContextRepository()))
                .csrf(csrf -> csrf.disable())
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.disable())
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .headers(headers -> headers
                        .referrerPolicy(policy -> policy.policy(ReferrerPolicy.NO_REFERRER))
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; script-src 'self'; style-src 'self'; " +
                                "img-src 'self' data:; connect-src 'self'; object-src 'none'; " +
                                "base-uri 'none'; frame-ancestors 'none'; form-action 'self'")))
                .build();
    }

    @Bean
    @org.springframework.core.annotation.Order(2)
    SecurityFilterChain securityFilterChain(HttpSecurity http, Problems problems, RateLimits limits,
                                            HttpSessionCsrfTokenRepository csrfTokens,
                                            HttpSessionSecurityContextRepository contexts,
                                            org.springframework.core.env.Environment environment,
                                            @Value("${anvaya.security.public-origin:}") String publicOrigin,
                                            @Value("${anvaya.security.absolute-session-lifetime:12h}") Duration absoluteLifetime,
                                            @Value("${anvaya.security.collector-limit:120}") int collectorLimit,
                                            @Value("${anvaya.security.collector-window:PT1M}") Duration collectorWindow,
                                            @Value("${anvaya.security.auth-ip-limit:60}") int authLimit,
                                            @Value("${anvaya.security.auth-ip-window:1m}") Duration authWindow,
                                            @Value("${anvaya.security.sign-in-ip-limit:30}") int signInLimit,
                                            @Value("${anvaya.security.sign-in-ip-window:15m}") Duration signInWindow,
                                            @Value("${anvaya.security.register-ip-limit:5}") int registerLimit,
                                            @Value("${anvaya.security.register-ip-window:1h}") Duration registerWindow) throws Exception {
        if (environment.acceptsProfiles(org.springframework.core.env.Profiles.of("prod")) && publicOrigin.isBlank()) {
            throw new IllegalArgumentException("Production public origin is required");
        }
        return http
                .securityContext(context -> context.securityContextRepository(contexts).requireExplicitSave(true))
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokens).csrfTokenRequestHandler(new CsrfTokenRequestHandler() {
                    private final XorCsrfTokenRequestAttributeHandler delegate = new XorCsrfTokenRequestAttributeHandler();
                    @Override public void handle(jakarta.servlet.http.HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response,
                                                 java.util.function.Supplier<CsrfToken> token) {
                        delegate.handle(request, response, token);
                    }
                    @Override public String resolveCsrfTokenValue(jakarta.servlet.http.HttpServletRequest request, CsrfToken token) {
                        if (java.util.Collections.list(request.getHeaders(token.getHeaderName())).size() != 1) return null;
                        return delegate.resolveCsrfTokenValue(request, token);
                    }
                }))
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.disable())
                .addFilterBefore(new AuthRequestFilter(problems, limits, publicOrigin, absoluteLifetime,
                        authLimit, authWindow, collectorLimit, collectorWindow, signInLimit, signInWindow, registerLimit, registerWindow), CsrfFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(EndpointRequest.to(HealthEndpoint.class, MetricsEndpoint.class)).permitAll()
                        .requestMatchers(EndpointRequest.toAnyEndpoint()).denyAll()
                        .requestMatchers(HttpMethod.GET, "/", "/index.html", "/assets/**", "/sign-in", "/register", "/workspace", "/pay").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/sign-in").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/me").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/sign-out").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/participants", "/api/v1/participants/{p}").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/participants").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/participants/{p}").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/groups", "/api/v1/groups/{g}", "/api/v1/groups/{g}/members").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/groups").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/groups/{g}/members/{p}").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/groups/{g}/members/{p}").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/collections", "/api/v1/collections/{c}", "/api/v1/collections/{c}/preview",
                                "/api/v1/collections/{c}/obligations", "/api/v1/collections/{c}/reconciliation", "/api/v1/obligations/{o}").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/obligations/{o}/payment-link",
                                "/api/v1/obligations/{o}/attempts", "/api/v1/obligations/{o}/attempts/{a}/deliveries", "/api/v1/obligations/{o}/payments", "/api/v1/obligations/{o}/payments/{p}").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/obligations/{o}/manual-payments",
                                "/api/v1/obligations/{o}/cancel", "/api/v1/obligations/{o}/payments/{p}/reverse").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/obligations/{o}/payment-links/{l}/revoke",
                                "/api/v1/obligations/{o}/payment-links/{l}/regenerate",
                                "/api/v1/obligations/{o}/reminder/prepare", "/api/v1/obligations/{o}/reminder/authorize-copy").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/collections", "/api/v1/collections/{c}/activate").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/collections/{c}/draft").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors.accessDeniedHandler((request, response, failure) -> {
                    if (request.getRequestURI().startsWith("/api/v1/")) {
                        problems.write(request, response, failure instanceof CsrfException
                                ? Problems.Code.CSRF_INVALID : Problems.Code.FORBIDDEN);
                    } else {
                        response.sendError(403);
                    }
                }).authenticationEntryPoint((request, response, failure) -> {
                    if (request.getRequestURI().startsWith("/api/v1/")) {
                        problems.write(request, response, Problems.Code.AUTHENTICATION_REQUIRED);
                    } else {
                        response.sendError(403);
                    }
                }))
                .headers(headers -> headers
                        .referrerPolicy(policy -> policy.policy(ReferrerPolicy.NO_REFERRER))
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; script-src 'self'; style-src 'self'; " +
                                "img-src 'self' data:; connect-src 'self'; object-src 'none'; " +
                                "base-uri 'none'; frame-ancestors 'none'; form-action 'self'")))
                .build();
    }
}
