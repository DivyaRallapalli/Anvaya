package com.anvaya.config.http;

/** Explicit, safe boundary rejection for parsed values and request query/path syntax. */
public final class ApiInputException extends RuntimeException {
    private final Problems.Code code;
    private final Problems.Issue issue;

    private ApiInputException(Problems.Code code, Problems.Issue issue) {
        super(code.name());
        this.code = code;
        this.issue = issue;
    }

    public static ApiInputException malformed() {
        return new ApiInputException(Problems.Code.MALFORMED_REQUEST, null);
    }

    public static ApiInputException invalidField(String field) {
        return new ApiInputException(Problems.Code.VALIDATION_FAILED,
                new Problems.Issue(field, "INVALID_VALUE", "Enter a valid value."));
    }

    public Problems.Code code() { return code; }
    public Problems.Issue issue() { return issue; }
}
