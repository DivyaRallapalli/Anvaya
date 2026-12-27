package com.anvaya.web;

import com.anvaya.links.api.LinkAccess;
import com.anvaya.application.AttemptTransactions;
import com.anvaya.config.http.ApiInputException;
import com.anvaya.config.http.Problems;
import com.anvaya.obligations.api.Attempts;
import com.anvaya.simulation.api.SimulationWork;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.ResponseEntity;
import com.anvaya.security.AuthRequestFilter;
import com.anvaya.obligations.api.ObligationReads;
import com.anvaya.security.RateLimits;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Duration;
import java.util.Collections;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import static com.anvaya.links.api.LinkAccess.Reason.INVALID_PAYMENT_LINK;
import static com.anvaya.web.ParticipantController.*;

@RestController
class GuestPaymentController {
    private final LinkAccess links;
    private final ObligationReads obligations;
    private final RateLimits limits;
    private final Attempts attempts;
    private final SimulationWork work;
    private final AttemptTransactions transactions;
    private final ObjectMapper mapper;
    private final Problems problems;
    private final int creationLimit;
    private final Duration creationWindow;
    private final String publicOrigin;
    private final int ipLimit;
    private final Duration ipWindow;
    private final int linkLimit;
    private final Duration linkWindow;

    GuestPaymentController(LinkAccess links, ObligationReads obligations, RateLimits limits,
            Attempts attempts, SimulationWork work, AttemptTransactions transactions, ObjectMapper mapper, Problems problems,
            @Value("${anvaya.security.attempt-creation-limit:5}") int creationLimit,
            @Value("${anvaya.security.attempt-creation-window:1m}") Duration creationWindow,
            @Value("${anvaya.security.public-origin:}") String publicOrigin,
            @Value("${anvaya.security.guest-ip-limit:180}") int ipLimit,
            @Value("${anvaya.security.guest-ip-window:1m}") Duration ipWindow,
            @Value("${anvaya.security.guest-link-limit:60}") int linkLimit,
            @Value("${anvaya.security.guest-link-window:1m}") Duration linkWindow) {
        this.links = links;
        this.obligations = obligations;
        this.limits = limits;
        this.attempts = attempts;
        this.work = work;
        this.transactions = transactions;
        this.mapper = mapper;
        this.problems = problems;
        this.creationLimit = creationLimit;
        this.creationWindow = creationWindow;
        this.publicOrigin = publicOrigin;
        this.ipLimit = ipLimit;
        this.ipWindow = ipWindow;
        this.linkLimit = linkLimit;
        this.linkWindow = linkWindow;
    }

    private record Credential(LinkAccess.Scope scope, String token) {
        @Override public String toString() { return "GuestCredential[redacted]"; }
    }
    private record Initiation(String obligationStatus, boolean canStartNewAttempt,
                              ObligationReads.GuestAttempt latestAttempt, int pollAfterSeconds) {}
    private record Outcome(Initiation body, Problems.Code conflict, boolean created) {}

    @GetMapping("/api/v1/guest/payment-request")
    public ObligationReads.GuestRequest getGuestPaymentRequest(HttpServletRequest request) {
        var credential = discover(request);
        var admitted = new java.util.concurrent.atomic.AtomicBoolean();
        return transactions.execute(() -> {
            authorize(credential, admitted);
            noQuery(request);
            try { emptyBody(request); }
            catch (IOException failure) { throw ApiInputException.malformed(); }
            var scope = credential.scope();
            attempts.resolveLatest(scope.collectorId(), scope.obligationId());
            return guest(scope);
        });
    }

    @PostMapping(value = "/api/v1/guest/payment-request/attempts", consumes = "application/json")
    public ResponseEntity<?> initiateGuestAttempt(HttpServletRequest request) {
        var credential = discover(request);
        var admitted = new java.util.concurrent.atomic.AtomicBoolean();
        var creationAdmitted = new java.util.concurrent.atomic.AtomicBoolean();
        // Read the bounded buffered request once; parse only after exact credential authorization.
        byte[] body;
        try { body = request.getInputStream().readAllBytes(); }
        catch (IOException failure) { throw ApiInputException.malformed(); }
        Outcome outcome = transactions.execute(() -> {
            authorize(credential, admitted);
            noQuery(request);
            Integer expected = expectation(body);
            var scope = credential.scope();
            var decision = attempts.resolveLatest(scope.collectorId(), scope.obligationId());
            var current = guest(scope);
            if ("PAID".equals(current.obligationStatus())) return new Outcome(null, Problems.Code.ALREADY_PAID, false);
            if ("CANCELLED".equals(current.obligationStatus())) return new Outcome(null, Problems.Code.OBLIGATION_CANCELLED, false);
            var latest = decision.latest();
            if (latest != null && "PENDING".equals(latest.status()))
                return new Outcome(new Initiation(current.obligationStatus(), false, current.latestAttempt(), 3), null, false);
            if (latest == null ? expected != null :
                    !"FAILED".equals(latest.status()) || !Integer.valueOf(latest.attemptNumber()).equals(expected)
                    || latest.attemptNumber() == Integer.MAX_VALUE)
                return new Outcome(null, Problems.Code.ATTEMPT_STATE_CHANGED, false);
            if (creationAdmitted.compareAndSet(false, true))
                limits.consume("attempt-creation:" + scope.collectorId() + ":" + scope.obligationId(), creationLimit, creationWindow);
            int number = latest == null ? 1 : latest.attemptNumber() + 1;
            var created = attempts.create(scope.collectorId(), scope.obligationId(), scope.linkId(), number, decision.time());
            work.schedule(scope.collectorId(), scope.obligationId(), Long.parseLong(created.id()), created.initiatedAt(), number, current.collectionTitle());
            var attempt = new ObligationReads.GuestAttempt(number, created.status(), created.initiatedAt(),
                    created.deadlineAt(), null, null);
            return new Outcome(new Initiation(current.obligationStatus(), false, attempt, 3), null, true);
        });
        // Conflicts are translated after commit so an elapsed timeout remains recorded.
        if (outcome.conflict() != null) return problems.response(request, outcome.conflict(), java.util.List.of());
        return ResponseEntity.status(outcome.created() ? 202 : 200).body(outcome.body());
    }

    private Integer expectation(byte[] body) {
        com.fasterxml.jackson.databind.JsonNode value;
        try { value = mapper.readTree(body); }
        catch (IOException failure) { throw ApiInputException.malformed(); }
        if (value == null || !value.isObject() || value.size() > 1) throw ApiInputException.malformed();
        if (!value.has("expectedLatestAttemptNumber")) {
            if (!value.isEmpty()) throw ApiInputException.malformed();
            throw ApiInputException.invalidField("expectedLatestAttemptNumber");
        }
        var number = value.get("expectedLatestAttemptNumber");
        if (number.isNull()) return null;
        if (!number.isIntegralNumber()) throw ApiInputException.malformed();
        if (!number.canConvertToInt() || number.intValue() < 1) throw ApiInputException.invalidField("expectedLatestAttemptNumber");
        return number.intValue();
    }

    private Credential discover(HttpServletRequest request) {
        limits.consume("guest-ip:" + request.getRemoteAddr(), ipLimit, ipWindow);
        if ((request.getHeader("Origin") != null || request.getHeader("Referer") != null
                || request.getHeader("Sec-Fetch-Site") != null || request.getHeader("Sec-Fetch-Mode") != null
                || request.getHeader("Sec-Fetch-Dest") != null)
                && !AuthRequestFilter.sameOrigin(request, publicOrigin))
            throw new org.springframework.security.access.AccessDeniedException("FORBIDDEN");
        var headers = Collections.list(request.getHeaders("Authorization"));
        if (headers.size() != 1 || !headers.getFirst().matches("PaymentLink [A-Za-z0-9_-]{43}"))
            throw invalidLink();
        String token = headers.getFirst().substring("PaymentLink ".length());
        var scope = links.discover(token).orElseThrow(GuestPaymentController::invalidLink);
        return new Credential(scope, token);
    }

    private void authorize(Credential credential, java.util.concurrent.atomic.AtomicBoolean admitted) {
        if (!links.matchesForUpdate(credential.scope(), credential.token())) throw invalidLink();
        if (admitted.compareAndSet(false, true))
            limits.consume("guest-link:" + credential.scope().linkId(), linkLimit, linkWindow);
    }

    private ObligationReads.GuestRequest guest(LinkAccess.Scope scope) {
        return obligations.guest(scope.collectorId(), scope.obligationId()).orElseThrow(GuestPaymentController::invalidLink);
    }

    private static LinkAccess.Rejection invalidLink() { return new LinkAccess.Rejection(INVALID_PAYMENT_LINK); }
}
