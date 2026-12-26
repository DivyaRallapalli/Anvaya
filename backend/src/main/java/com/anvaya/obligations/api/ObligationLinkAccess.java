package com.anvaya.obligations.api;

/** Minimal obligation lookup for payment links. Requires the caller's transaction. */
public interface ObligationLinkAccess {
    boolean lockOwned(long collectorId, long obligationId, boolean write);
    enum Eligibility { PAYABLE, PAID, CANCELLED, MISSING }
    Eligibility eligibility(long collectorId, long obligationId);
    boolean isPayable(long collectorId, long obligationId);
}
