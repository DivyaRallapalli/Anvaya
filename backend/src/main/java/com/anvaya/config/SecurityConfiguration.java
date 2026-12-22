package com.anvaya.config;

import com.anvaya.config.http.Problems;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.boot.actuate.autoconfigure.security.servlet.EndpointRequest;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, Problems problems) throws Exception {
        return http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(EndpointRequest.to(HealthEndpoint.class)).permitAll()
                        .requestMatchers(EndpointRequest.toAnyEndpoint()).denyAll()
                        .requestMatchers(HttpMethod.GET, "/", "/index.html", "/assets/**").permitAll()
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
                        problems.write(request, response, Problems.Code.FORBIDDEN);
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
