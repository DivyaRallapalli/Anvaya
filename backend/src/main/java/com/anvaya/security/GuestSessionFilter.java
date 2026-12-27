package com.anvaya.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/** Prevent framework request processing from accessing a collector session on the exact guest routes. */
public final class GuestSessionFilter extends OncePerRequestFilter {
    public static boolean matches(HttpServletRequest request) {
        String path = request.getContextPath() + "/api/v1/guest/payment-request";
        return ("GET".equals(request.getMethod()) && path.equals(request.getRequestURI()))
                || ("POST".equals(request.getMethod()) && (path + "/attempts").equals(request.getRequestURI()));
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) { return !matches(request); }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        chain.doFilter(new HttpServletRequestWrapper(request) {
            @Override public HttpSession getSession(boolean create) {
                if (create) throw new IllegalStateException("Guest session creation is prohibited");
                return null;
            }
            @Override public HttpSession getSession() { return getSession(true); }
            @Override public String getRequestedSessionId() { return null; }
            @Override public boolean isRequestedSessionIdValid() { return false; }
            @Override public boolean isRequestedSessionIdFromCookie() { return false; }
            @Override public boolean isRequestedSessionIdFromURL() { return false; }
            @Override public String changeSessionId() { throw new IllegalStateException("Guest session creation is prohibited"); }
        }, response);
    }
}
