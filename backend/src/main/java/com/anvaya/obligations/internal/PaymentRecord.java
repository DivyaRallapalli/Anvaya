package com.anvaya.obligations.internal;

import com.anvaya.obligations.api.ManualPayments.Command;
import com.anvaya.obligations.api.ObligationReads.Payment;
import com.anvaya.obligations.api.ObligationReads.Reversal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/** Internal persisted receipt, including immutable original facts and any historical reversal. */
record PaymentRecord(long id, long collectorId, long obligationId, String channel, long amountPaise,
                     Long attemptId, UUID simulatedReference, UUID manualRequestId, LocalDate paymentDate,
                     String externalUpiReference, Long recordedBy, Instant recordedAt,
                     Long reversedBy, Instant reversedAt, String reversalReason) {
    boolean matches(long owner, long obligation, Command command) {
        return collectorId == owner && obligationId == obligation && amountPaise == command.amountPaise()
                && channel.equals(command.channel().name()) && paymentDate.equals(command.paymentDate())
                && Objects.equals(externalUpiReference, command.externalUpiReference());
    }

    Payment view() {
        return new Payment(Long.toString(id), Long.toString(obligationId), channel, Long.toString(amountPaise), "INR",
                string(attemptId), string(simulatedReference), string(manualRequestId), paymentDate,
                externalUpiReference, string(recordedBy), recordedAt, reversedAt == null ? "ACTIVE" : "REVERSED",
                reversedAt == null ? null : new Reversal(string(reversedBy), reversedAt, reversalReason));
    }

    private static String string(Object value) { return value == null ? null : value.toString(); }

    @Override public String toString() { return "PaymentRecord[redacted]"; }
}
