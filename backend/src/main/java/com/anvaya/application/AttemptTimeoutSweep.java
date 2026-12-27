package com.anvaya.application;

import com.anvaya.obligations.api.Attempts;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class AttemptTimeoutSweep {
    private final Attempts attempts;
    private final AttemptTransactions transactions;
    private final int batch;

    public AttemptTimeoutSweep(Attempts attempts, AttemptTransactions transactions,
                               @Value("${anvaya.simulation.timeout-batch:100}") int batch) {
        if (batch < 1 || batch > 500) throw new IllegalArgumentException("Invalid timeout batch");
        this.attempts = attempts;
        this.transactions = transactions;
        this.batch = batch;
    }

    @Scheduled(fixedDelayString = "${anvaya.simulation.timeout-sweep-delay:5s}",
            initialDelayString = "${anvaya.simulation.timeout-sweep-delay:5s}")
    public void sweep() {
        try {
            for (var candidate : attempts.expiredCandidates(batch)) {
                try {
                    transactions.execute(() -> { attempts.resolveCandidate(candidate); return null; });
                } catch (RuntimeException failure) {
                    LoggerFactory.getLogger(getClass()).warn("Attempt timeout candidate resolution failed");
                }
            }
        } catch (RuntimeException failure) {
            LoggerFactory.getLogger(getClass()).warn("Attempt timeout discovery failed");
        }
    }
}
