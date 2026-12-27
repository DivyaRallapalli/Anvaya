package com.anvaya.web;

import com.anvaya.collections.api.CollectionAccess;
import com.anvaya.application.AttemptTransactions;
import com.anvaya.obligations.api.Attempts;
import com.anvaya.obligations.api.SimulationResults;
import com.anvaya.obligations.api.ManualPayments;
import com.anvaya.obligations.api.ObligationLinkAccess;
import com.anvaya.config.http.*;
import com.anvaya.obligations.api.ObligationReads;
import com.anvaya.reconciliation.api.Reporting;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.anvaya.web.ParticipantController.*;

@RestController
@RequestMapping("/api/v1")
class ReportingController {
    private final Reporting reporting;
    private final Problems problems;
    private final Attempts attempts;
    private final SimulationResults results;
    private final ObligationLinkAccess obligations;
    private final AttemptTransactions transactions;
    ReportingController(Reporting reporting, Problems problems, Attempts attempts,
                        ObligationLinkAccess obligations, AttemptTransactions transactions, SimulationResults results) {
        this.reporting=reporting;
        this.results=results;
        this.problems=problems;
        this.attempts=attempts;
        this.obligations=obligations;
        this.transactions=transactions;
    }
    @GetMapping("/collections/{c}/obligations")
    ObligationReads.Page listObligations(@PathVariable String c,HttpServletRequest request) throws IOException {
        emptyBody(request);
        var pagination=ApiValues.Pagination.fromQuery(request.getParameterMap(),Set.of("status"));
        String status=request.getParameter("status");
        if (status!=null && !Set.of("PAID","OUTSTANDING","OVERDUE","CANCELLED").contains(status))
            throw ApiInputException.malformed();
        return reporting.obligations(owner(),id(c),pagination.page(),pagination.size(),status);
    }
    @GetMapping("/collections/{c}/reconciliation")
    Reporting.Reconciliation getReconciliation(@PathVariable String c,HttpServletRequest request) throws IOException {
        noQuery(request);
        emptyBody(request);
        return reporting.reconciliation(owner(),id(c));
    }
    @GetMapping("/obligations/{o}")
    ObligationReads.Detail getObligation(@PathVariable String o,HttpServletRequest request) throws IOException {
        noQuery(request);
        emptyBody(request);
        long owner=owner(), obligation=id(o);
        return transactions.execute(() -> {
            resolve(owner, obligation);
            return reporting.obligation(owner,obligation);
        });
    }
    @GetMapping("/obligations/{o}/attempts")
    Attempts.Page listAttempts(@PathVariable String o,HttpServletRequest request) throws IOException {
        emptyBody(request);
        var pagination=ApiValues.Pagination.fromQuery(request.getParameterMap(),Set.of());
        long owner=owner(), obligation=id(o);
        return transactions.execute(() -> {
            resolve(owner, obligation);
            return attempts.list(owner, obligation, pagination.page(), pagination.size());
        });
    }

    @GetMapping("/obligations/{o}/attempts/{a}/deliveries")
    SimulationResults.Page listDeliveries(@PathVariable String o, @PathVariable String a,
                                                                  HttpServletRequest request) throws IOException {
        emptyBody(request);
        var pagination = ApiValues.Pagination.fromQuery(request.getParameterMap(), Set.of());
        return results.list(owner(), id(o), id(a), pagination.page(), pagination.size());
    }

    @ExceptionHandler(ManualPayments.Rejection.class)
    ResponseEntity<Problems.Problem> rejectedDelivery(ManualPayments.Rejection failure, HttpServletRequest request) {
        return problems.response(request, Problems.Code.valueOf(failure.reason().name()), List.of());
    }

    private void resolve(long owner, long obligation) {
        if (!obligations.lockOwned(owner, obligation, true))
            throw new CollectionAccess.Rejection(CollectionAccess.Reason.RESOURCE_NOT_FOUND);
        attempts.resolveLatest(owner, obligation);
    }

    @ExceptionHandler(CollectionAccess.Rejection.class)
    ResponseEntity<Problems.Problem> rejected(CollectionAccess.Rejection failure,HttpServletRequest request) {
        return problems.response(request,Problems.Code.valueOf(failure.reason().name()),List.of());
    }
}
