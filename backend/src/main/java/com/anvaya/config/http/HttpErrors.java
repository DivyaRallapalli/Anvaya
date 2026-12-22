package com.anvaya.config.http;

import jakarta.servlet.http.HttpServletRequest;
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
    private final Problems problems;

    public HttpErrors(Problems problems) { this.problems = problems; }

    @ExceptionHandler({HttpMessageNotReadableException.class, ServletRequestBindingException.class,
            MethodArgumentTypeMismatchException.class})
    ResponseEntity<Problems.Problem> malformed(HttpServletRequest request) {
        return problems.response(request, MALFORMED_REQUEST, List.of());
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

    @ExceptionHandler(Exception.class)
    ResponseEntity<Problems.Problem> unexpected(HttpServletRequest request) {
        return problems.response(request, INTERNAL_ERROR, List.of());
    }
}
