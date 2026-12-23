package com.anvaya.identity.api;

public final class IdentityRejection extends RuntimeException {
    public enum Reason { VALIDATION_FAILED, PASSWORD_POLICY_VIOLATION, EMAIL_ALREADY_REGISTERED,
        INVALID_CREDENTIALS, AUTHENTICATION_REQUIRED }

    private final Reason reason;
    private final String field;

    public IdentityRejection(Reason reason, String field) {
        super(reason.name());
        this.reason = reason;
        this.field = field;
    }
    public Reason reason() { return reason; }
    public String field() { return field; }
}
