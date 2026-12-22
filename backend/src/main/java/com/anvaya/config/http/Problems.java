package com.anvaya.config.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

@Component
public class Problems {
    public enum Code {
        MALFORMED_REQUEST(400), AUTHENTICATION_REQUIRED(401), INVALID_CREDENTIALS(401),
        CSRF_INVALID(403), FORBIDDEN(403), RESOURCE_NOT_FOUND(404),
        INVALID_PAYMENT_LINK(404), REQUEST_TOO_LARGE(413), UNSUPPORTED_MEDIA_TYPE(415),
        EMAIL_ALREADY_REGISTERED(409), STALE_DRAFT_VERSION(409), COLLECTION_ACTIVATED(409),
        ROSTER_CHANGED(409), COLLECTION_NOT_ACTIVATED(409), ALREADY_PAID(409), OBLIGATION_CANCELLED(409),
        DUPLICATE_UPI_REFERENCE(409), MANUAL_REQUEST_CONFLICT(409), PAYMENT_ALREADY_REVERSED(409),
        PAYMENT_NOT_REVERSIBLE(409), STALE_PAYMENT_LINK(409), OBLIGATION_NOT_PAYABLE(409),
        PAYMENT_LINK_NOT_VALID(409), ATTEMPT_STATE_CHANGED(409),
        VALIDATION_FAILED(422), PASSWORD_POLICY_VIOLATION(422), INVALID_PARTICIPANT_SELECTION(422),
        EMPTY_PARTICIPANT_SELECTION(422), FULL_AMOUNT_REQUIRED(422), INVALID_PAYMENT_FIELDS(422), RATE_LIMIT_EXCEEDED(429), INTERNAL_ERROR(500),
        TEMPORARY_FAILURE(503), COMMAND_OUTCOME_UNKNOWN(503), LINK_CREDENTIAL_UNAVAILABLE(503);

        private final int status;
        Code(int status) { this.status = status; }
    }

    public record Issue(String field, String code, String message) {}
    public record Problem(String type, String title, int status, String code, String requestId,
                          @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                          List<Issue> errors) {}

    private final ObjectMapper mapper;
    private final String typeBase;

    public Problems(ObjectMapper mapper,
                    @Value("${anvaya.http.problem-type-base:https://anvaya.example/problems}") String typeBase) {
        this.mapper = mapper;
        this.typeBase = typeBase.replaceAll("/+$", "");
    }

    public Problem create(HttpServletRequest request, Code code, List<Issue> issues) {
        return new Problem(typeBase + "/" + code.name().toLowerCase(Locale.ROOT).replace('_', '-'),
                HttpStatus.valueOf(code.status).getReasonPhrase(), code.status, code.name(),
                (String) request.getAttribute(ApiRequestFilter.REQUEST_ID), issues);
    }

    public ResponseEntity<Problem> response(HttpServletRequest request, Code code, List<Issue> issues) {
        return ResponseEntity.status(code.status).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(create(request, code, issues));
    }

    public void write(HttpServletRequest request, HttpServletResponse response, Code code) throws IOException {
        response.setStatus(code.status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), create(request, code, List.of()));
    }
}
