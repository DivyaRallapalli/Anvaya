package com.anvaya.web;

import com.anvaya.config.http.ApiInputException;
import com.anvaya.config.http.ApiValues;
import com.anvaya.config.http.Problems;
import com.anvaya.obligations.api.ManualPayments;
import com.anvaya.obligations.api.ObligationReads.Obligation;
import com.anvaya.obligations.api.ObligationReads.Payment;
import com.anvaya.security.RateLimits;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.anvaya.web.ParticipantController.*;

@RestController
@RequestMapping("/api/v1/obligations/{o}")
class ManualPaymentController {
    record Request(String manualRequestId, String channel, String amountPaise, String paymentDate,
                   String externalUpiReference) {
        @Override public String toString() { return "ManualPaymentRequest[redacted]"; }
    }

    record ReasonRequest(String reason) {
        @Override public String toString() { return "ReasonRequest[redacted]"; }
    }

    private final ManualPayments payments;
    private final Problems problems;
    private final RateLimits limits;

    ManualPaymentController(ManualPayments payments, Problems problems, RateLimits limits) {
        this.payments = payments;
        this.problems = problems;
        this.limits = limits;
    }

    @PostMapping(value = "/manual-payments", consumes = "application/json")
    ResponseEntity<ManualPayments.Result> confirmManualPayment(@PathVariable String o, @RequestBody Request input,
                                                               HttpServletRequest request) {
        noQuery(request);
        long owner = owner();
        limits.consume("financial:" + owner, 30, Duration.ofMinutes(1));
        var result = payments.confirm(owner, id(o), command(input));
        if (result.replayed()) return ResponseEntity.ok(result);
        return ResponseEntity.created(URI.create("/api/v1/obligations/" + o + "/payments/" + result.payment().id())).body(result);
    }

    @PostMapping(value = "/payments/{p}/reverse", consumes = "application/json")
    Payment reverseManualPayment(@PathVariable String o, @PathVariable String p, @RequestBody ReasonRequest input,
                                 HttpServletRequest request) {
        noQuery(request);
        long owner = owner();
        limits.consume("financial:" + owner, 30, Duration.ofMinutes(1));
        return payments.reverse(owner, id(o), id(p), input.reason());
    }

    @PostMapping(value = "/cancel", consumes = "application/json")
    Obligation cancelObligation(@PathVariable String o, @RequestBody ReasonRequest input,
                                HttpServletRequest request) {
        noQuery(request);
        long owner = owner();
        limits.consume("financial:" + owner, 30, Duration.ofMinutes(1));
        return payments.cancel(owner, id(o), input.reason());
    }

    @GetMapping("/payments")
    ManualPayments.Page listPayments(@PathVariable String o, HttpServletRequest request) throws IOException {
        emptyBody(request);
        var pagination = ApiValues.Pagination.fromQuery(request.getParameterMap(), Set.of());
        return payments.list(owner(), id(o), pagination.page(), pagination.size());
    }

    @GetMapping("/payments/{p}")
    Payment getPayment(@PathVariable String o, @PathVariable String p, HttpServletRequest request) throws IOException {
        noQuery(request);
        emptyBody(request);
        return payments.get(owner(), id(o), id(p));
    }

    private static ManualPayments.Command command(Request input) {
        if (input.manualRequestId() == null || input.channel() == null || input.amountPaise() == null || input.paymentDate() == null)
            throw ApiInputException.invalidField("manualPayment");
        try {
            return new ManualPayments.Command(ApiValues.uuid(input.manualRequestId()), ManualPayments.Channel.valueOf(input.channel()),
                    ApiValues.positive(input.amountPaise()), ApiValues.date(input.paymentDate()), input.externalUpiReference());
        } catch (IllegalArgumentException | ArithmeticException | java.time.DateTimeException invalid) {
            throw new ManualPayments.Rejection(ManualPayments.Reason.INVALID_PAYMENT_FIELDS);
        }
    }

    @ExceptionHandler(ManualPayments.Rejection.class)
    ResponseEntity<Problems.Problem> rejected(ManualPayments.Rejection failure, HttpServletRequest request) {
        return problems.response(request, Problems.Code.valueOf(failure.reason().name()),
                failure.reason() == ManualPayments.Reason.VALIDATION_FAILED
                        ? List.of(new Problems.Issue("reason", "INVALID_VALUE", "Enter a nonblank reason of 1–500 characters."))
                        : List.of());
    }
}
