package com.anvaya.collections.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public interface CollectionAccess {
    record Terms(String title, long amountPaise, LocalDate dueDate) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Collection(String id, String groupId, String title, String amountPaise, LocalDate dueDate,
                      String currency, String status, String draftVersion, Instant createdAt, Instant updatedAt,
                      Instant activatedAt, int selectedParticipantCount, String projectedExpectedPaise, com.anvaya.obligations.api.ObligationReads.Totals totals) {}
    record Page(List<Collection> items, int page, int size, String totalItems) {}
    record Participant(String id, String name, boolean currentGroupMember) {}
    record Issue(String field, String code, String message) {}
    record Preview(String collectionId, String draftVersion, String title, String amountPaise, LocalDate dueDate,
                   String currency, List<Participant> participants, int participantCount, String projectedExpectedPaise,
                   boolean canActivate, List<Issue> validationIssues) {}
    record ActivationResult(String collectionId, String status, String draftVersion, int issuedObligationCount,
                            Instant activatedAt, boolean replayed) {}
    enum Reason { RESOURCE_NOT_FOUND, STALE_DRAFT_VERSION, COLLECTION_ACTIVATED, COLLECTION_NOT_ACTIVATED, INVALID_PARTICIPANT_SELECTION,
        ROSTER_CHANGED, EMPTY_PARTICIPANT_SELECTION, TEMPORARY_FAILURE }
    class Rejection extends RuntimeException {
        private final Reason reason;
        public Rejection(Reason reason) { super(reason.name()); this.reason = reason; }
        public Reason reason() { return reason; }
    }
    Collection create(long owner, long group, Terms terms, List<Long> ids);
    Collection edit(long owner, long id, long version, Terms terms, List<Long> ids);
    Collection get(long owner, long id);
    void requireActivated(long owner, long id);
    Page list(long owner, int page, int size, String status);
    Preview preview(long owner, long id);
    ActivationResult activate(long owner, long id, long reviewedVersion);
}
