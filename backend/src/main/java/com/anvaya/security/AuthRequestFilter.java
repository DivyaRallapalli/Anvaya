package com.anvaya.security;

import com.anvaya.config.http.Problems;
import com.anvaya.identity.api.CollectorPrincipal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import static com.anvaya.config.http.Problems.Code.*;

/** Security checks before CSRF and controller decoding. Uses the container-resolved remote address; direct forwarding headers are ignored. */
public final class AuthRequestFilter extends OncePerRequestFilter {
    public static final String AUTHENTICATED_AT = AuthRequestFilter.class.getName() + ".authenticatedAt";
    private static final Set<String> BOOTSTRAP = Set.of("GET /api/v1/auth/csrf", "POST /api/v1/auth/register", "POST /api/v1/auth/sign-in");
    private static final Set<String> PROTECTED = Set.of("GET /api/v1/auth/me", "POST /api/v1/auth/sign-out");
    private final Problems problems;
    private final RateLimits limits;
    private final String publicOrigin;
    private final Duration absoluteLifetime;
    private final int authLimit;
    private final Duration authWindow;
    private final int collectorLimit;
    private final Duration collectorWindow;
    private final int signInLimit;
    private final Duration signInWindow;
    private final int registerLimit;
    private final Duration registerWindow;

    public AuthRequestFilter(Problems problems, RateLimits limits, String publicOrigin, Duration absoluteLifetime,
                             int authLimit, Duration authWindow, int collectorLimit, Duration collectorWindow,
                             int signInLimit, Duration signInWindow,
                             int registerLimit, Duration registerWindow) {
        this.problems = problems;
        this.limits = limits;
        if (!publicOrigin.isBlank()) {
            URI configured = URI.create(publicOrigin);
            if (!"https".equals(configured.getScheme()) || configured.getHost() == null || configured.getRawUserInfo() != null
                    || !configured.getRawPath().isEmpty() || configured.getRawQuery() != null || configured.getRawFragment() != null) {
                throw new IllegalArgumentException("Public origin must be an HTTPS origin without a path");
            }
        }
        this.publicOrigin = publicOrigin;
        this.absoluteLifetime = absoluteLifetime;
        this.authLimit = authLimit;
        this.authWindow = authWindow;
        this.collectorLimit = collectorLimit;
        this.collectorWindow = collectorWindow;
        this.signInLimit = signInLimit;
        this.signInWindow = signInWindow;
        this.registerLimit = registerLimit;
        this.registerWindow = registerWindow;
    }

    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(request.getContextPath() + "/api/v1/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String operation = request.getMethod() + " " + path;
        boolean collectorOperation = operation.matches("(GET|POST) /api/v1/participants")
                || operation.matches("(GET|PUT) /api/v1/participants/[^/]+")
                || operation.matches("(GET|POST) /api/v1/groups")
                || operation.matches("GET /api/v1/groups/[^/]+(/members)?")
                || operation.matches("(PUT|DELETE) /api/v1/groups/[^/]+/members/[^/]+")
                || operation.matches("(GET|POST) /api/v1/collections")
                || operation.matches("GET /api/v1/collections/[^/]+(/preview|/obligations|/reconciliation)?")
                || operation.matches("GET /api/v1/obligations/[^/]+(/payment-link|/attempts)?")
                || operation.matches("GET /api/v1/obligations/[^/]+/attempts/[^/]+/deliveries")
                || operation.matches("GET /api/v1/obligations/[^/]+/payments(/[^/]+)?")
                || operation.matches("POST /api/v1/obligations/[^/]+/(manual-payments|cancel)")
                || operation.matches("POST /api/v1/obligations/[^/]+/payments/[^/]+/reverse")
                || operation.matches("POST /api/v1/obligations/[^/]+/reminder/(prepare|authorize-copy)")
                || operation.matches("POST /api/v1/obligations/[^/]+/payment-links/[^/]+/(revoke|regenerate)")
                || operation.matches("PUT /api/v1/collections/[^/]+/draft")
                || operation.matches("POST /api/v1/collections/[^/]+/activate");
        boolean protectedOperation = PROTECTED.contains(operation) || collectorOperation;
        if (!BOOTSTRAP.contains(operation) && !protectedOperation) {
            problems.write(request, response, FORBIDDEN);
            return;
        }
        try {
            String ip = request.getRemoteAddr();
            if (!collectorOperation) limits.consume("auth-ip:" + ip, authLimit, authWindow);
            if (operation.equals("POST /api/v1/auth/sign-in")) {
                limits.consume("signin-ip:" + ip, signInLimit, signInWindow);
            } else if (operation.equals("POST /api/v1/auth/register")) {
                limits.consume("register-ip:" + ip, registerLimit, registerWindow);
            }
        } catch (RateLimits.Throttled failure) {
            response.setHeader("Retry-After", Long.toString(failure.retryAfter()));
            problems.write(request, response, RATE_LIMIT_EXCEEDED);
            return;
        }
        if (!request.getMethod().equals("GET") && !sameOrigin(request, publicOrigin)) {
            problems.write(request, response, FORBIDDEN);
            return;
        }
        var session = request.getSession(false);
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        boolean authenticated = authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof CollectorPrincipal;
        if (authenticated) {
            Object started = session == null ? null : session.getAttribute(AUTHENTICATED_AT);
            if (!(started instanceof Instant since) || !Instant.now().isBefore(since.plus(absoluteLifetime))) {
                if (session != null) session.invalidate();
                SecurityContextHolder.clearContext();
                authenticated = false;
            }
        }
        if (protectedOperation && !authenticated) {
            problems.write(request, response, AUTHENTICATION_REQUIRED);
            return;
        }
        if (collectorOperation) {
            try {
                limits.consume("collector:" + ((CollectorPrincipal) authentication.getPrincipal()).id(), collectorLimit, collectorWindow);
            } catch (RateLimits.Throttled failure) {
                response.setHeader("Retry-After", Long.toString(failure.retryAfter()));
                problems.write(request, response, RATE_LIMIT_EXCEEDED);
                return;
            }
        }
        chain.doFilter(request, response);
    }

    public static boolean sameOrigin(HttpServletRequest request, String publicOrigin) {
        String expected = publicOrigin.isBlank() ? requestOrigin(request) : publicOrigin;
        String origin = request.getHeader("Origin");
        if (origin != null) return expected.equals(origin) && java.util.Collections.list(request.getHeaders("Origin")).size() == 1;
        String referer = request.getHeader("Referer");
        if (referer != null) {
            try {
                URI uri = URI.create(referer);
                return uri.getRawUserInfo() == null && expected.equals(uri.getScheme() + "://" + uri.getRawAuthority());
            } catch (IllegalArgumentException invalid) { return false; }
        }
        return "same-origin".equals(request.getHeader("Sec-Fetch-Site"));
    }

    private static String requestOrigin(HttpServletRequest request) {
        int port = request.getServerPort();
        boolean defaultPort = request.isSecure() ? port == 443 : port == 80;
        return request.getScheme() + "://" + request.getServerName() + (defaultPort ? "" : ":" + port);
    }
}
