package com.anvaya.identity.api;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Trusted, credential-free principal established only by the identity provider. */
public record CollectorPrincipal(long id, String displayName, String email) {
    public static CollectorPrincipal current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof CollectorPrincipal collector) {
            return collector;
        }
        throw new IdentityRejection(IdentityRejection.Reason.AUTHENTICATION_REQUIRED, null);
    }

    public IdentityAccess.Account account() {
        return new IdentityAccess.Account(Long.toString(id), displayName, email);
    }

    @Override public String toString() { return "Authenticated collector"; }
}
