package com.anvaya.config.http;

import jakarta.servlet.http.HttpServletRequest;
import com.anvaya.identity.api.IdentityRejection;
import com.anvaya.security.RateLimits;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.List;

import static com.anvaya.config.http.Problems.Code.*;

@RestControllerAdvice
public class HttpErrors {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(HttpErrors.class);
    private final Problems problems;

    public HttpErrors(Problems problems) { this.problems = problems; }

    @ExceptionHandler({HttpMessageNotReadableException.class, ServletRequestBindingException.class,
            MethodArgumentTypeMismatchException.class})
    ResponseEntity<Problems.Problem> malformed(HttpServletRequest request) {
        return problems.response(request, MALFORMED_REQUEST, List.of());
    }

    @ExceptionHandler(com.anvaya.links.api.LinkAccess.Rejection.class)
    ResponseEntity<Problems.Problem> link(HttpServletRequest request, com.anvaya.links.api.LinkAccess.Rejection failure) {
        var code = switch (failure.reason()) {
            case RESOURCE_NOT_FOUND -> RESOURCE_NOT_FOUND;
            case INVALID_PAYMENT_LINK -> INVALID_PAYMENT_LINK;
            case STALE_PAYMENT_LINK -> STALE_PAYMENT_LINK;
            case PAYMENT_LINK_NOT_VALID -> PAYMENT_LINK_NOT_VALID;
            case OBLIGATION_NOT_PAYABLE -> OBLIGATION_NOT_PAYABLE;
            case ALREADY_PAID -> ALREADY_PAID;
            case OBLIGATION_CANCELLED -> OBLIGATION_CANCELLED;
            case TEMPORARY_FAILURE -> TEMPORARY_FAILURE;
            case LINK_CREDENTIAL_UNAVAILABLE, DIGEST_COLLISION -> request.getRequestURI().startsWith("/api/v1/guest/")
                    ? TEMPORARY_FAILURE : LINK_CREDENTIAL_UNAVAILABLE;
            case INELIGIBLE -> INTERNAL_ERROR;
        };
        return problems.response(request, code, List.of());
    }

    @ExceptionHandler(IdentityRejection.class)
    ResponseEntity<Problems.Problem> identity(HttpServletRequest request, IdentityRejection failure) {
        var code = Problems.Code.valueOf(failure.reason().name());
        var issues = failure.field() == null ? List.<Problems.Issue>of() : List.of(
                new Problems.Issue(failure.field(), code.name(), code == PASSWORD_POLICY_VIOLATION
                        ? "Choose a password of 15–128 characters that is not commonly used." : "Enter a valid value."));
        return problems.response(request, code, issues);
    }

    @ExceptionHandler(RateLimits.Throttled.class)
    ResponseEntity<Problems.Problem> throttled(HttpServletRequest request, RateLimits.Throttled failure) {
        var problem = problems.response(request, RATE_LIMIT_EXCEEDED, List.of());
        return ResponseEntity.status(429).contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                .header("Retry-After", Long.toString(failure.retryAfter())).body(problem.getBody());
    }

    @ExceptionHandler(ApiInputException.class)
    ResponseEntity<Problems.Problem> input(HttpServletRequest request, ApiInputException failure) {
        return problems.response(request, failure.code(), failure.issue() == null
                ? List.of() : List.of(failure.issue()));
    }

    @ExceptionHandler(org.springframework.web.method.annotation.HandlerMethodValidationException.class)
    ResponseEntity<Problems.Problem> methodValidation(HttpServletRequest request) {
        return problems.response(request, MALFORMED_REQUEST, List.of());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Problems.Problem> media(HttpServletRequest request) {
        return problems.response(request, UNSUPPORTED_MEDIA_TYPE, List.of());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<Problems.Problem> validation(HttpServletRequest request, MethodArgumentNotValidException failure) {
        var issues = failure.getBindingResult().getFieldErrors().stream()
                .map(error -> new Problems.Issue(error.getField(), "INVALID_VALUE", "Enter a valid value."))
                .distinct().toList();
        return problems.response(request, VALIDATION_FAILED, issues);
    }

    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    ResponseEntity<?> missingResource(HttpServletRequest request) {
        if (request.getAttribute(ApiRequestFilter.REQUEST_ID) == null) return ResponseEntity.notFound().build();
        return problems.response(request, RESOURCE_NOT_FOUND, List.of());
    }

    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    ResponseEntity<Problems.Problem> denied(HttpServletRequest request) {
        return problems.response(request, FORBIDDEN, List.of());
    }

    @ExceptionHandler({org.springframework.dao.TransientDataAccessException.class,
            org.springframework.dao.DataAccessResourceFailureException.class,
            org.springframework.transaction.CannotCreateTransactionException.class})
    ResponseEntity<Problems.Problem> temporaryFailure(HttpServletRequest request) {
        return problems.response(request, TEMPORARY_FAILURE, List.of());
    }

    @ExceptionHandler(org.springframework.transaction.TransactionSystemException.class)
    ResponseEntity<Problems.Problem> transactionFailure(HttpServletRequest request) {
        var code = "GET".equals(request.getMethod()) ? TEMPORARY_FAILURE : COMMAND_OUTCOME_UNKNOWN;
        return problems.response(request, code, List.of());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Problems.Problem> unexpected(HttpServletRequest request, Exception failure) {
        // Correlate unexpected failures without logging exception messages, SQL, parameters or request data.
        String sqlState = "none";
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.sql.SQLException sql && sql.getSQLState() != null
                    && sql.getSQLState().matches("[A-Z0-9]{5}")) {
                sqlState = sql.getSQLState();
                break;
            }
        }
        LOG.error("Unexpected API failure type={} sqlState={}", failure.getClass().getName(), sqlState);
        return problems.response(request, INTERNAL_ERROR, List.of());
    }
}
