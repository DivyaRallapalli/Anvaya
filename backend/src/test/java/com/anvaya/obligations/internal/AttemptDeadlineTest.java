package com.anvaya.obligations.internal;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AttemptDeadlineTest {
    @Test
    void exactBoundaryUsesMicrosecondPrecisionWithoutGracePeriod() {
        Instant deadline = Instant.parse("2026-12-27T10:00:00Z");
        assertFalse(AttemptService.deadlineReached(deadline.minusNanos(1000), deadline));
        assertTrue(AttemptService.deadlineReached(deadline, deadline));
        assertTrue(AttemptService.deadlineReached(deadline.plusNanos(1000), deadline));
    }
}
