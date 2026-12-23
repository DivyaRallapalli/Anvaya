package com.anvaya.web;

import com.anvaya.config.http.ApiInputException;
import com.anvaya.identity.api.CollectorPrincipal;
import com.anvaya.identity.api.IdentityAccess;
import com.anvaya.identity.api.IdentityAccess.Account;
import com.anvaya.security.AuthRequestFilter;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfLogoutHandler;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {
    record CsrfBootstrap(String token, String headerName) {}
    record RegisterRequest(String displayName, String email, String password) {
        @Override public String toString() { return "RegisterRequest[redacted]"; }
    }
    record SignInRequest(String email, String password) {
        @Override public String toString() { return "SignInRequest[redacted]"; }
    }

    private final IdentityAccess identity;
    private final AuthenticationManager authentication;
    private final SessionAuthenticationStrategy sessionStrategy;
    private final HttpSessionSecurityContextRepository contexts;
    private final HttpSessionCsrfTokenRepository csrfTokens;
    private final String cookieName;
    private final boolean secureCookie;

    AuthController(IdentityAccess identity, AuthenticationManager authentication, SessionAuthenticationStrategy sessionStrategy,
                   HttpSessionSecurityContextRepository contexts, HttpSessionCsrfTokenRepository csrfTokens,
                   @Value("${server.servlet.session.cookie.name}") String cookieName,
                   @Value("${server.servlet.session.cookie.secure}") boolean secureCookie) {
        this.identity = identity;
        this.authentication = authentication;
        this.sessionStrategy = sessionStrategy;
        this.contexts = contexts;
        this.csrfTokens = csrfTokens;
        this.cookieName = cookieName;
        this.secureCookie = secureCookie;
    }

    @GetMapping("/csrf")
    CsrfBootstrap getCsrf(CsrfToken token, HttpServletRequest request) throws IOException {
        requireEmptyBody(request);
        return new CsrfBootstrap(token.getToken(), token.getHeaderName());
    }

    @PostMapping(value = "/register", consumes = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    Account register(@RequestBody RegisterRequest input, HttpServletRequest request) {
        requireNoQuery(request);
        return identity.register(input.displayName(), input.email(), input.password());
    }

    @PostMapping(value = "/sign-in", consumes = "application/json")
    Account signIn(@RequestBody SignInRequest input, HttpServletRequest request, HttpServletResponse response) {
        requireNoQuery(request);
        var result = authentication.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(input.email(), input.password()));
        sessionStrategy.onAuthentication(result, request, response);
        request.getSession().setAttribute(AuthRequestFilter.AUTHENTICATED_AT, Instant.now());
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(result);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        return ((CollectorPrincipal) result.getPrincipal()).account();
    }

    @GetMapping("/me")
    Account getMe(HttpServletRequest request) throws IOException {
        requireEmptyBody(request);
        return CollectorPrincipal.current().account();
    }

    @PostMapping("/sign-out")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signOut(HttpServletRequest request, HttpServletResponse response) throws IOException {
        requireEmptyBody(request);
        var current = SecurityContextHolder.getContext().getAuthentication();
        new CsrfLogoutHandler(csrfTokens).logout(request, response, current);
        new SecurityContextLogoutHandler().logout(request, response, current);
        var expired = new Cookie(cookieName, "");
        expired.setMaxAge(0);
        expired.setHttpOnly(true);
        expired.setSecure(secureCookie);
        expired.setPath("/");
        expired.setAttribute("SameSite", "Lax");
        response.addCookie(expired);
    }

    private static void requireEmptyBody(HttpServletRequest request) throws IOException {
        requireNoQuery(request);
        if (request.getInputStream().read() != -1) throw ApiInputException.malformed();
    }

    private static void requireNoQuery(HttpServletRequest request) {
        if (request.getQueryString() != null) throw ApiInputException.malformed();
    }
}
