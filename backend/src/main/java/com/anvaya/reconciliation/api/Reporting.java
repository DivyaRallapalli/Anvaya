package com.anvaya.reconciliation.api;

import com.anvaya.obligations.api.ObligationReads;
import java.time.Instant;
import java.time.LocalDate;

public interface Reporting {
    record Reconciliation(String collectionId, Instant asOf, LocalDate businessDate, String currency,
                          ObligationReads.Totals totals, ObligationReads.Counts obligationCounts) {}
    Reconciliation reconciliation(long owner, long cycle);
    ObligationReads.Page obligations(long owner, long cycle, int page, int size, String status);
    ObligationReads.Detail obligation(long owner, long id);
}
