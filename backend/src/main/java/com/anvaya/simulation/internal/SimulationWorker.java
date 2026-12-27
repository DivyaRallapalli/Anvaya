package com.anvaya.simulation.internal;

import com.anvaya.obligations.api.SimulationResults;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.atomic.AtomicLong;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.postgresql.util.PSQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "anvaya.simulation.worker-enabled", havingValue = "true", matchIfMissing = true)
class SimulationWorker {
    private static final Logger LOG = LoggerFactory.getLogger(SimulationWorker.class);
    private final WorkQueue queue;
    private final SimulationResults results;
    private final MeterRegistry metrics;
    private final AtomicLong readyDepth = new AtomicLong();
    private final AtomicLong claimedDepth = new AtomicLong();
    private final AtomicLong oldestReadySeconds = new AtomicLong();

    SimulationWorker(WorkQueue queue, SimulationResults results, MeterRegistry metrics) {
        this.queue = queue;
        this.results = results;
        this.metrics = metrics;
        metrics.gauge("anvaya.simulation.ready.depth", readyDepth);
        metrics.gauge("anvaya.simulation.claimed.depth", claimedDepth);
        metrics.gauge("anvaya.simulation.oldest.ready.seconds", oldestReadySeconds);
    }

    @Scheduled(fixedDelayString = "${anvaya.simulation.poll-delay:1s}", initialDelayString = "${anvaya.simulation.poll-delay:1s}")
    public void poll() {
        try {
            queue.claim().ifPresent(this::process);
        } catch (RuntimeException failure) {
            event("queue_failure");
            LOG.warn("Simulation work queue operation failed");
        }
    }

    private void process(WorkQueue.Claim claim) {
        Timer.Sample processing = Timer.start(metrics);
        try {
            var disposition = deliver(claim);
            metrics.counter("anvaya.simulation.deliveries", "disposition", disposition.name()).increment();
            Duration delay = Duration.between(claim.createdAt(), Instant.now());
            metrics.timer("anvaya.simulation.delay").record(delay.isNegative() ? Duration.ZERO : delay);
        } catch (RuntimeException failure) {
            event("processing_failure");
            LOG.warn("Simulation result processing failed");
            queue.fail(claim).forEach(state -> event(state.equals("READY") ? "retry" : "exhausted"));
            return;
        } finally {
            processing.stop(metrics.timer("anvaya.simulation.processing"));
        }
        // Acknowledgment failure leaves the claim recoverable; a stale owner cannot update it.
        event(queue.acknowledge(claim) ? "completed" : "lost_claim");
    }

    private SimulationResults.Disposition deliver(WorkQueue.Claim claim) {
        var delivery = new SimulationResults.Delivery(claim.owner(), claim.attempt(), claim.result(), claim.result());
        for (int attempt = 0; ; attempt++) {
            try {
                return results.deliver(delivery);
            } catch (RuntimeException failure) {
                if (attempt == 2 || !retryable(failure)) throw failure;
                try { Thread.sleep(ThreadLocalRandom.current().nextLong(5, 25)); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw failure; }
            }
        }
    }

    private static boolean retryable(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null
                    && Set.of("40P01", "40001", "55P03").contains(sql.getSQLState())) return true;
            if (cause instanceof PSQLException sql && "23505".equals(sql.getSQLState()) && sql.getServerErrorMessage() != null)
                return Set.of("uq_payment_simulated_reference", "uq_active_payment", "uq_payment_attempt")
                        .contains(sql.getServerErrorMessage().getConstraint());
        }
        return false;
    }

    @Scheduled(fixedDelayString = "${anvaya.simulation.recovery-delay:5s}", initialDelayString = "${anvaya.simulation.recovery-delay:5s}")
    public void recover() {
        try {
            queue.recover().forEach(state -> event(state.equals("READY") ? "recovered" : "exhausted"));
            var backlog = queue.backlog();
            readyDepth.set(backlog.ready());
            claimedDepth.set(backlog.claimed());
            oldestReadySeconds.set(backlog.oldestReadySeconds());
        } catch (RuntimeException failure) {
            event("recovery_failure");
            LOG.warn("Simulation lease recovery failed");
        }
    }

    private void event(String event) {
        metrics.counter("anvaya.simulation.work", "event", event).increment();
        LOG.atInfo().addKeyValue("event", event).log("Simulation work lifecycle");
    }
}
