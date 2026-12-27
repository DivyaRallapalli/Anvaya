package com.anvaya.obligations.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Internal-only trusted delivery and owner-scoped audit reads. */
public interface SimulationResults {
    enum Outcome { SUCCESS, FAILURE }
    enum Classification { FIRST, DUPLICATE, CONFLICTING, LATE }
    enum Disposition { ACCEPTED_SUCCESS, ACCEPTED_FAILURE, REJECTED_PAID, REJECTED_CANCELLED, TIMED_OUT, PRESERVED_TERMINAL }
    record Result(UUID id, Outcome outcome) {}
    record Delivery(long owner, long attempt, Result canonical, Result received) {}
    record Occurrence(String id, String attemptId, UUID resultId, Outcome receivedOutcome,
                      Classification classification, Disposition disposition, String reasonCode,
                      Instant receivedAt, Instant processedAt) {}
    record Page(List<Occurrence> items, int page, int size, String totalItems) {}

    Disposition deliver(Delivery delivery);
    Page list(long owner, long obligation, long attempt, int page, int size);
}
