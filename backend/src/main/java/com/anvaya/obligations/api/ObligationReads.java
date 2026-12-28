package com.anvaya.obligations.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public interface ObligationReads {
    record AsOf(Instant instant, LocalDate date) {}
    record Totals(String expectedPaise, String collectedPaise, String outstandingPaise, String overduePaise,
                  String cancelledPaise, String completionPercentDisplay) {}
    record Counts(int paid, int outstanding, int overdue, int cancelled) {}
    record Summary(Totals totals, Counts counts) {}
    record Cancellation(Instant cancelledAt, String cancelledBy, String reason) {}
    record Obligation(String id, String collectionId, String participantId, String participantNameAtIssue,
                      String amountPaise, String currency, LocalDate dueDate, String status, Instant issuedAt,
                      Cancellation cancellation) {}
    record Reversal(String reversedBy, Instant reversedAt, String reason) {}
    record Payment(String id, String obligationId, String channel, String amountPaise, String currency,
                   String attemptId, String simulatedReference, String manualRequestId, LocalDate paymentDate,
                   String externalUpiReference, String recordedBy, Instant recordedAt, String status, Reversal reversal) {}
    record Attempt(String id, String obligationId, int attemptNumber, String status, Instant initiatedAt,
                   Instant deadlineAt, Instant resolvedAt, String failureReason, String acceptedPaymentId) {}
    record Detail(@com.fasterxml.jackson.annotation.JsonUnwrapped Obligation obligation, Payment activePayment, Attempt latestAttempt) {}
    record ReminderTerms(String collectionTitle, String amountPaise, LocalDate dueDate) {}
    java.util.Optional<ReminderTerms> reminderTerms(long owner, long obligation);
    record GuestAttempt(int attemptNumber, String status, Instant initiatedAt, Instant deadlineAt,
                        Instant resolvedAt, String failureReason) {}
    record GuestRequest(String collectorDisplayName, String participantLabel, String collectionTitle,
                        String amountPaise, String currency, LocalDate dueDate, String obligationStatus,
                        boolean canStartNewAttempt, GuestAttempt latestAttempt, Integer pollAfterSeconds) {}
    java.util.Optional<GuestRequest> guest(long owner, long obligation);
    record Page(List<Obligation> items, int page, int size, String totalItems) {}
    AsOf asOf();
    Summary summary(long owner, long cycle, LocalDate date);
    Page list(long owner, long cycle, int page, int size, String status, LocalDate date);
    java.util.Optional<Detail> detail(long owner, long obligation, LocalDate date);
}
