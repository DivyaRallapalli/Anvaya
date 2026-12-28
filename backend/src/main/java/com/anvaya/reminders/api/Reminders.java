package com.anvaya.reminders.api;

import java.time.Instant;

public interface Reminders {
    record Reminder(String obligationId, String linkId, String message, Instant validatedAt) {
        @Override public String toString() { return "Reminder[redacted]"; }
    }

    Reminder prepare(long owner, long obligation);
    Reminder authorizeCopy(long owner, long obligation, long reviewedLinkId);
}
