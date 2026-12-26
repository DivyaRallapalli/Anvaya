package com.anvaya.obligations.api;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface ManualPayments {
    enum Channel { MANUAL_CASH, MANUAL_UPI }
    record Command(UUID manualRequestId, Channel channel, long amountPaise, LocalDate paymentDate,
                   String externalUpiReference) {
        @Override public String toString() { return "ManualPaymentCommand[redacted]"; }
    }
    record Result(@JsonUnwrapped ObligationReads.Payment payment, boolean replayed) {}
    record Page(List<ObligationReads.Payment> items, int page, int size, String totalItems) {}
    enum Reason {
        RESOURCE_NOT_FOUND, ALREADY_PAID, OBLIGATION_CANCELLED, MANUAL_REQUEST_CONFLICT,
        PAYMENT_ALREADY_REVERSED, PAYMENT_NOT_REVERSIBLE, VALIDATION_FAILED,
        DUPLICATE_UPI_REFERENCE, FULL_AMOUNT_REQUIRED, INVALID_PAYMENT_FIELDS, TEMPORARY_FAILURE
    }
    final class Rejection extends RuntimeException {
        private final Reason reason;
        public Rejection(Reason reason) { super(reason.name()); this.reason = reason; }
        public Reason reason() { return reason; }
    }

    Result confirm(long owner, long obligation, Command command);
    ObligationReads.Payment reverse(long owner, long obligation, long payment, String reason);
    ObligationReads.Obligation cancel(long owner, long obligation, String reason);
    Page list(long owner, long obligation, int page, int size);
    ObligationReads.Payment get(long owner, long obligation, long payment);
}
