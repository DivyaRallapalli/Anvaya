package com.anvaya.obligations.api;

import java.time.Instant;
import java.util.List;

/** Collection activation only, inside its locked READ COMMITTED transaction. */
public interface ObligationIssuance {
    record Issued(long id, long participantId) {}

    final class SelectionConflict extends RuntimeException {
        public SelectionConflict() { super("Obligation selection already issued"); }
    }

    Issued issue(long collectorId, long cycleId, long participantId, String issuedName, Instant issuedAt);
    List<Issued> issued(long collectorId, long cycleId);
}
