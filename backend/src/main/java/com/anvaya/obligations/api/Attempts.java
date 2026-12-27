package com.anvaya.obligations.api;

import java.time.Instant;
import java.util.List;
import com.anvaya.obligations.api.ObligationReads.Attempt;

public interface Attempts {
    record Page(List<Attempt> items, int page, int size, String totalItems) {}
    record Candidate(long owner, long obligation, long attemptId) {}
    record Decision(Attempt latest, Instant time) {}

    /** Requires an owned obligation write lock (and exact link lock for guest access). */
    Decision resolveLatest(long owner, long obligation);
    /** Insert a pending attempt using the protected decision time. */
    Attempt create(long owner, long obligation, long link, int number, Instant time);
    Page list(long owner, long obligation, int page, int size);
    List<Candidate> expiredCandidates(int limit);
    /** Revalidate a discovered candidate under the owned obligation lock. */
    void resolveCandidate(Candidate candidate);
}
