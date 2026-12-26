package com.anvaya.web;

import com.anvaya.collections.api.CollectionAccess;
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
    ReportingController(Reporting reporting, Problems problems) {
        this.reporting=reporting;
        this.problems=problems;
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
        return reporting.obligation(owner(),id(o));
    }
    @ExceptionHandler(CollectionAccess.Rejection.class)
    ResponseEntity<Problems.Problem> rejected(CollectionAccess.Rejection failure,HttpServletRequest request) {
        return problems.response(request,Problems.Code.valueOf(failure.reason().name()),List.of());
    }
}
