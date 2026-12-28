package com.anvaya.links.api;

import java.util.Optional;
import java.time.Instant;
import java.util.function.Supplier;

/** Trusted in-process interface. Owners must come from authorized server context. */
public interface LinkAccess {
    record Scope(long collectorId, long obligationId, long linkId) {}

    enum Reason { RESOURCE_NOT_FOUND, LINK_CREDENTIAL_UNAVAILABLE, DIGEST_COLLISION, TEMPORARY_FAILURE, INELIGIBLE, STALE_PAYMENT_LINK, ALREADY_PAID, OBLIGATION_CANCELLED, INVALID_PAYMENT_LINK, PAYMENT_LINK_NOT_VALID, OBLIGATION_NOT_PAYABLE }

    final class Rejection extends RuntimeException {
        private final Reason reason;

        public Rejection(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() { return reason; }
    }

    record Link(String id, String obligationId, String status, String previousLinkId,
                Instant issuedAt, Instant revokedAt, String shareUrl) {
        @Override public String toString() { return "Link[redacted]"; }
    }

    Link latest(long owner, long obligation);
    Link revoke(Scope scope);
    Link regenerate(Scope predecessor);

    /** Run the entire activation command in a fresh transaction, at most three times on digest collision or a known transient lock/serialization failure.
     * Invoke outside any transaction and repeat all authorization and state checks inside the callback.
     */
    default <T> T retryIssuance(Supplier<T> activation) { return retryLinkTransaction(activation); }

    /** Retry a complete, independently opened link-related transaction. */
    <T> T retryLinkTransaction(Supplier<T> operation);

    /** Caller holds the owned obligation lock. Lock and recover the exact current valid link. */
    Link reminderLink(long owner, long obligation, Long reviewedLinkId);

    /** Requires the caller's READ COMMITTED transaction and an existing owned obligation.
     * Returns the generated link ID only. Any failure must roll back the caller's transaction.
     */
    long issueInitial(long collectorId, long obligationId);

    /** Verify the exact freshly issued, valid root in the caller's activation transaction. */
    boolean isInitial(Scope scope);

    /** Unlocked discovery only. No authorization is established until exact revalidation under locks. */
    Optional<Scope> discover(String token);

    /** Revalidate the exact capability and scope under obligation/link locks.
     * For a protected operation, keep the caller's transaction open through the action or read.
     */
    boolean matches(Scope scope, String token);

    /** Revalidate with obligation and exact link write locks for initiation/timeout. */
    boolean matchesForUpdate(Scope scope, String token);

    /** Recover an owner-authorized exact valid link under the common locks. */
    String recoverShareUrl(Scope scope);
}
