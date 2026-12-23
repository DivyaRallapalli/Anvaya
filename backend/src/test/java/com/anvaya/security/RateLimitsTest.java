package com.anvaya.security;

import java.time.Duration;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RateLimitsTest {
    @Test void simultaneousReservationsCannotExceedBudgetAndSuccessReleases() throws Exception {
        var limits = new RateLimits(10, 2);
        var start = new CyclicBarrier(12);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = java.util.stream.IntStream.range(0, 12).mapToObj(i -> executor.submit(() -> {
                start.await();
                try (var reservation = limits.reserve("email:fixture", 5, Duration.ofMinutes(15))) {
                    reservation.failed();
                    return true;
                } catch (RateLimits.Throttled throttled) { return false; }
            })).toList();
            int allowed = 0;
            for (var future : futures) if (future.get(5, TimeUnit.SECONDS)) allowed++;
            assertEquals(5, allowed);
        }
        assertTrue(assertThrows(RateLimits.Throttled.class,
                () -> limits.consume("email:fixture", 5, Duration.ofMinutes(15))).retryAfter() > 0);
        try (var ignored = limits.reserve("email:other", 1, Duration.ofMinutes(15))) {}
        assertDoesNotThrow(() -> limits.consume("email:other", 1, Duration.ofMinutes(15)));
    }

    @Test void capacityAndExpiry() throws Exception {
        var limits = new RateLimits(1, 1);
        limits.consume("first", 1, Duration.ofMillis(20));
        assertThrows(RateLimits.Throttled.class, () -> limits.consume("second", 1, Duration.ofSeconds(1)));
        Thread.sleep(40);
        assertDoesNotThrow(() -> limits.consume("second", 1, Duration.ofSeconds(1)));
    }
}
