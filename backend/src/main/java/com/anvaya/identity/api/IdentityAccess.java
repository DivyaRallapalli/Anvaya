package com.anvaya.identity.api;

/** Account creation is independent of session establishment. */
public interface IdentityAccess {
    Account register(String displayName, String email, String password);

    record Account(String id, String displayName, String email) {}
}
