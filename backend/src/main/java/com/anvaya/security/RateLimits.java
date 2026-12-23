package com.anvaya.security;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Fixed windows with atomic admission, bounded key cardinality and hashing concurrency. */
@Component
public class RateLimits {
    public static final class Throttled extends RuntimeException {
        private final long retryAfter;
        Throttled(long retryAfter) { super("RATE_LIMIT_EXCEEDED"); this.retryAfter = retryAfter; }
        public long retryAfter() { return retryAfter; }
    }

    private static final class Window {
        final long expiresAt;
        int used;
        Window(long expiresAt) { this.expiresAt = expiresAt; }
    }
    private final Map<String, Window> windows = new HashMap<>();
    private final int capacity;
    private final Semaphore hashing;
    private long nextCleanup = System.nanoTime();

    public RateLimits(@Value("${anvaya.security.rate-key-capacity:10000}") int capacity,
                      @Value("${anvaya.security.hash-concurrency:2}") int concurrency) {
        if (capacity < 1 || concurrency < 1) throw new IllegalArgumentException("Invalid admission configuration");
        this.capacity = capacity;
        hashing = new Semaphore(concurrency);
    }

    public synchronized void consume(String key, int limit, Duration interval) {
        reserve(key, limit, interval);
    }

    /** Reserve before verification; successful or interrupted verifications release the reservation. */
    public synchronized Reservation reserve(String key, int limit, Duration interval) {
        if (limit < 1 || interval.isZero() || interval.isNegative()) throw new IllegalArgumentException("Invalid rate limit");
        long now = System.nanoTime();
        if (now - nextCleanup >= 0 || windows.size() >= capacity) {
            windows.values().removeIf(window -> now - window.expiresAt >= 0);
            nextCleanup = now + Duration.ofSeconds(1).toNanos();
        }
        Window window = windows.get(key);
        if (window == null || now - window.expiresAt >= 0) {
            if (window == null && windows.size() >= capacity) {
                long earliest = windows.values().stream().mapToLong(existing -> existing.expiresAt - now).min().orElse(0);
                throw new Throttled(secondsUntil(earliest));
            }
            window = new Window(now + interval.toNanos());
            windows.put(key, window);
        }
        if (window.used >= limit) {
            throw new Throttled(secondsUntil(window.expiresAt - now));
        }
        window.used++;
        return new Reservation(key, window);
    }

    private static long secondsUntil(long nanos) {
        return Math.max(1, (nanos + 999_999_999L) / 1_000_000_000L);
    }

    public final class Reservation implements AutoCloseable {
        private final String key;
        private final Window window;
        private boolean failed;
        private boolean closed;
        private Reservation(String key, Window window) { this.key = key; this.window = window; }
        public void failed() { failed = true; }
        @Override public void close() {
            synchronized (RateLimits.this) {
                if (!closed && !failed) {
                    window.used--;
                    if (window.used == 0) windows.remove(key, window);
                }
                closed = true;
            }
        }
    }

    public <T> T hashWork(java.util.function.Supplier<T> work) {
        if (!hashing.tryAcquire()) throw new Throttled(1);
        try { return work.get(); }
        finally { hashing.release(); }
    }
}
