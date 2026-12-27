package com.anvaya.simulation.internal;

import com.anvaya.simulation.api.SimulationWork;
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
    enum Outcome { SUCCESS, FAILURE }

    SimulationWorkService(JdbcTemplate jdbc, @Value("${anvaya.simulation.delay:5s}") Duration delay,
                          @Value("${anvaya.simulation.planned-outcome:SUCCESS}") Outcome outcome) {
        if (delay.isNegative() || delay.compareTo(Duration.ofMinutes(10)) > 0)
            throw new IllegalArgumentException("Invalid simulation delay");
        this.jdbc = jdbc;
        this.delay = delay;
        this.outcome = outcome;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void schedule(long collector, long attempt, Instant initiatedAt) {
        // Persist the trusted configured scenario once; per-fixture demo routing belongs to delivery.
        jdbc.update("""
                insert into simulation_work(collector_id,attempt_id,result_id,planned_outcome,available_at)
                values (?,?,?,?,?)
                """, collector, attempt, UUID.randomUUID(), outcome.name(), initiatedAt.plus(delay).atOffset(ZoneOffset.UTC));
    }
}
