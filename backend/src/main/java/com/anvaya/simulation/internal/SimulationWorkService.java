package com.anvaya.simulation.internal;

import com.anvaya.simulation.api.SimulationWork;
import com.anvaya.obligations.api.ObligationReads;
import org.springframework.core.env.Environment;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class SimulationWorkService implements SimulationWork {
    private final JdbcTemplate jdbc;
    private final Duration delay;
    private final Outcome outcome;
    private final boolean demo;
    private final ObligationReads obligations;
    enum Outcome { SUCCESS, FAILURE }

    SimulationWorkService(JdbcTemplate jdbc, ObligationReads obligations, Environment environment,
                          @Value("${anvaya.simulation.delay:5s}") Duration delay,
                          @Value("${anvaya.simulation.planned-outcome:SUCCESS}") Outcome outcome) {
        if (delay.isNegative() || delay.compareTo(Duration.ofMinutes(10)) > 0)
            throw new IllegalArgumentException("Invalid simulation delay");
        this.jdbc = jdbc;
        this.obligations = obligations;
        this.delay = delay;
        this.outcome = outcome;
        this.demo = environment.matchesProfiles("demo & !prod");
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void schedule(long collector, long obligation, long attempt, Instant initiatedAt, int attemptNumber, String collectionTitle) {
        // The demo policy uses the server's immutable issued collection and participant identity.
        Outcome planned = outcome;
        if (demo && "Simulation demonstration".equals(collectionTitle)) {
            String name = obligations.detail(collector, obligation, obligations.asOf().date()).orElseThrow().obligation().participantNameAtIssue();
            if ("Failure Retry".equals(name)) planned = attemptNumber == 1 ? Outcome.FAILURE : Outcome.SUCCESS;
            if ("Successful Payment".equals(name)) planned = Outcome.SUCCESS;
        }
        jdbc.update("""
                insert into simulation_work(collector_id,attempt_id,result_id,planned_outcome,available_at)
                values (?,?,?,?,?)
                """, collector, attempt, UUID.randomUUID(), planned.name(), initiatedAt.plus(delay).atOffset(ZoneOffset.UTC));
    }
}
