package com.anvaya.simulation.internal;

import com.anvaya.obligations.api.SimulationResults;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(isolation = Isolation.READ_COMMITTED)
class WorkQueue {
    record Claim(long id, long owner, long attempt, UUID token, SimulationResults.Result result, Instant createdAt) {}
    record Backlog(long ready, long claimed, long oldestReadySeconds) {}
    private final JdbcTemplate jdbc;
    private final long leaseMillis;
    private final int maximumClaims;
    private final int maintenanceBatch;

    WorkQueue(JdbcTemplate jdbc, @Value("${anvaya.simulation.lease:30s}") Duration lease,
              @Value("${anvaya.simulation.maximum-claims:5}") int maximumClaims,
              @Value("${anvaya.simulation.recovery-batch:100}") int maintenanceBatch) {
        if (lease.toMillis() < 1 || lease.compareTo(Duration.ofMinutes(10)) > 0 || maximumClaims < 1 || maximumClaims > 20
                || maintenanceBatch < 1 || maintenanceBatch > 500) throw new IllegalArgumentException("Invalid simulation worker configuration");
        this.jdbc = jdbc;
        this.leaseMillis = lease.toMillis();
        this.maximumClaims = maximumClaims;
        this.maintenanceBatch = maintenanceBatch;
    }

    public Optional<Claim> claim() {
        return jdbc.query("""
                with candidate as (
                    select id from simulation_work where state='READY' and available_at<=clock_timestamp()
                      and claim_count<? order by available_at,id limit 1 for update skip locked
                ) update simulation_work w set state='CLAIMED', claim_token=?,
                    lease_until=clock_timestamp() + ? * interval '1 millisecond',
                    claim_count=claim_count+1, updated_at=clock_timestamp()
                from candidate c where w.id=c.id returning w.*
                """, (r,n) -> new Claim(r.getLong("id"), r.getLong("collector_id"), r.getLong("attempt_id"),
                r.getObject("claim_token", UUID.class), new SimulationResults.Result(r.getObject("result_id", UUID.class),
                SimulationResults.Outcome.valueOf(r.getString("planned_outcome"))), r.getTimestamp("created_at").toInstant()),
                maximumClaims, UUID.randomUUID(), leaseMillis).stream().findFirst();
    }

    public boolean acknowledge(Claim claim) {
        if (!lockCurrent(claim)) return false;
        return jdbc.update("""
                update simulation_work set state='COMPLETED', completed_at=clock_timestamp(),
                    claim_token=null, lease_until=null, updated_at=clock_timestamp()
                where id=? and state='CLAIMED' and claim_token=? and lease_until>clock_timestamp()
                """, claim.id(), claim.token()) == 1;
    }

    // Acquire the queue row before the wall-clock lease check, including when a lock holder
    // delays acknowledgment past expiry without changing the row.
    private boolean lockCurrent(Claim claim) {
        return !jdbc.queryForList("""
                select id from simulation_work where id=? and state='CLAIMED' and claim_token=? for update
                """, Long.class, claim.id(), claim.token()).isEmpty();
    }

    // Retry schedule: 2, 4, 8, 16 seconds, capped at 16 plus up to 250 ms jitter.
    private static final String RETRY = """
            update simulation_work w set state=case when claim_count>=? then 'EXHAUSTED' else 'READY' end,
                exhausted_at=case when claim_count>=? then clock_timestamp() else null end,
                available_at=case when claim_count>=? then available_at else clock_timestamp()
                    + (power(2, least(claim_count,4)) + random()/4) * interval '1 second' end,
                claim_token=null, lease_until=null, last_error_code=?, last_error_at=clock_timestamp(), updated_at=clock_timestamp()
            """;

    public List<String> fail(Claim claim) {
        if (!lockCurrent(claim)) return List.of();
        return jdbc.queryForList(RETRY + " where id=? and state='CLAIMED' and claim_token=? and lease_until>clock_timestamp() returning state",
                String.class, maximumClaims, maximumClaims, maximumClaims, "PROCESSING_FAILURE", claim.id(), claim.token());
    }

    @Transactional(readOnly = true)
    public Backlog backlog() {
        return jdbc.queryForObject("""
                select count(*) filter (where state='READY') as ready,
                    count(*) filter (where state='CLAIMED') as claimed,
                    coalesce(greatest(0, extract(epoch from clock_timestamp()-min(available_at) filter (where state='READY'))),0)::bigint as oldest
                from simulation_work where state in ('READY','CLAIMED')
                """, (r,n) -> new Backlog(r.getLong("ready"), r.getLong("claimed"), r.getLong("oldest")));
    }

    public List<String> recover() {
        var states = new java.util.ArrayList<>(jdbc.queryForList("""
                with candidate as (select id from simulation_work where state='CLAIMED' and lease_until<=clock_timestamp()
                    order by lease_until,id limit ? for update skip locked)
                """ + RETRY + " from candidate c where w.id=c.id and w.state='CLAIMED' and w.lease_until<=clock_timestamp() returning w.state",
                String.class, maintenanceBatch, maximumClaims, maximumClaims, maximumClaims, "LEASE_EXPIRED"));
        states.addAll(jdbc.queryForList("""
                with candidate as (select id from simulation_work where state='READY' and claim_count>=?
                    order by available_at,id limit ? for update skip locked)
                update simulation_work w set state='EXHAUSTED', exhausted_at=clock_timestamp(),
                    last_error_code='CLAIM_BUDGET', last_error_at=clock_timestamp(), updated_at=clock_timestamp()
                from candidate c where w.id=c.id returning w.state
                """, String.class, maximumClaims, maintenanceBatch));
        return states;
    }
}
