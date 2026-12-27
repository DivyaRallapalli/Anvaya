package com.anvaya.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import jakarta.servlet.http.HttpServletRequest;

import static org.junit.jupiter.api.Assertions.*;

class GuestSessionFilterTest {
    @Test
    void exactGuestReadCannotTouchSessionButOtherRoutesRetainAccess() throws Exception {
        var filter = new GuestSessionFilter();
        var guest = new MockHttpServletRequest("GET", "/api/v1/guest/payment-request");
        var session = new MockHttpSession();
        guest.setSession(session);
        filter.doFilter(guest, new MockHttpServletResponse(), (request, response) -> {
            var isolated = (HttpServletRequest) request;
            assertNull(isolated.getSession(false));
            assertThrows(IllegalStateException.class, isolated::getSession);
        });
        var initiation = new MockHttpServletRequest("POST", "/api/v1/guest/payment-request/attempts");
        initiation.setSession(session);
        filter.doFilter(initiation, new MockHttpServletResponse(), (request, response) -> {
            assertNull(((HttpServletRequest) request).getSession(false));
        });
        for (var route : new String[][] {
                {"GET", "/api/v1/guest/payment-request/attempts"},
                {"POST", "/api/v1/guest/payment-request/attempts/extra"},
                {"GET", "/api/v1/auth/me"},
                {"POST", "/api/v1/auth/sign-in"},
                {"POST", "/api/v1/guest/payment-request"},
                {"GET", "/api/v1/guest/payment-request/extra"}}) {
            var other = new MockHttpServletRequest(route[0], route[1]);
            other.setSession(session);
            filter.doFilter(other, new MockHttpServletResponse(), (request, response) ->
                    assertSame(session, ((HttpServletRequest) request).getSession()));
        }
    }
}
