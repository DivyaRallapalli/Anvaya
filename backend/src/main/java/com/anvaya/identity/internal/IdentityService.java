package com.anvaya.identity.internal;

import com.anvaya.identity.api.*;
import com.anvaya.security.RateLimits;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import static com.anvaya.identity.api.IdentityRejection.Reason.*;

@Service
class IdentityService implements IdentityAccess, AuthenticationProvider {
    private final CollectorRepository collectors;
    private final PasswordEncoder passwords;
    private final RateLimits limits;
    private final Set<String> blocked;
    private final String dummyHash;
    private final int failedLimit;
    private final Duration failedWindow;

    IdentityService(CollectorRepository collectors, PasswordEncoder passwords, RateLimits limits,
                    @Value("${anvaya.security.password-blocklist:classpath:identity/common-passwords.txt}") Resource blocklist,
                    @Value("${anvaya.security.failed-sign-in-limit:5}") int failedLimit,
                    @Value("${anvaya.security.failed-sign-in-window:15m}") Duration failedWindow) throws IOException {
        this.collectors = collectors;
        this.passwords = passwords;
        this.limits = limits;
        this.failedLimit = failedLimit;
        this.failedWindow = failedWindow;
        try (var lines = new BufferedReader(new InputStreamReader(blocklist.getInputStream(), StandardCharsets.UTF_8))) {
            blocked = lines.lines().filter(line -> !line.isBlank() && !line.startsWith("#"))
                    .map(line -> java.text.Normalizer.normalize(line, java.text.Normalizer.Form.NFC).toLowerCase(Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet());
        }
        if (blocked.isEmpty()) throw new IllegalStateException("Password blocklist must contain entries");
        dummyHash = passwords.encode(java.util.UUID.randomUUID().toString());
    }

    @Override
    public Account register(String displayName, String email, String password) {
        String name = IdentityPolicy.displayName(displayName);
        String canonical = IdentityPolicy.email(email);
        String normalized = IdentityPolicy.password(password, true);
        if (blocked.contains(normalized.toLowerCase(Locale.ROOT))) {
            throw new IdentityRejection(PASSWORD_POLICY_VIOLATION, "password");
        }
        String hash = limits.hashWork(() -> passwords.encode(normalized));
        // Repository transaction has rolled back before translating a named uniqueness failure.
        try {
            return collectors.saveAndFlush(new Collector(canonical, name, hash)).principal().account();
        } catch (DataIntegrityViolationException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException violation && "uq_collector_email".equals(violation.getConstraintName())) {
                    throw new IdentityRejection(EMAIL_ALREADY_REGISTERED, null);
                }
            }
            throw failure;
        }
    }

    @Override
    public Authentication authenticate(Authentication request) {
        String email = IdentityPolicy.email((String) request.getPrincipal());
        String password = IdentityPolicy.password((String) request.getCredentials(), false);
        try (var reservation = limits.reserve("email:" + email, failedLimit, failedWindow)) {
            return limits.hashWork(() -> {
                var collector = collectors.findByEmail(email).orElse(null);
                String hash = collector == null ? dummyHash : collector.passwordHash();
                boolean matches = passwords.matches(password, hash);
                if (collector == null || !matches) {
                    reservation.failed();
                    throw new IdentityRejection(INVALID_CREDENTIALS, null);
                }
                CollectorPrincipal principal = collector.principal();
                if (passwords.upgradeEncoding(hash)) {
                    collectors.upgradeHash(principal.id(), hash, passwords.encode(password));
                }
                return UsernamePasswordAuthenticationToken.authenticated(principal, null,
                        AuthorityUtils.createAuthorityList("ROLE_COLLECTOR"));
            });
        }
    }

    @Override public boolean supports(Class<?> type) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(type);
    }
}
