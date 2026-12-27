package com.anvaya.obligations.internal;

import com.anvaya.obligations.api.ObligationLinkAccess;
import com.anvaya.obligations.api.ManualPayments;
import com.anvaya.obligations.api.SimulationResults;
import java.sql.Timestamp;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import static com.anvaya.obligations.api.SimulationResults.Classification.*;
import static com.anvaya.obligations.api.SimulationResults.Disposition.*;

@Service
class SimulationResultService implements SimulationResults {
    private final JdbcTemplate jdbc;
    private final ObligationLinkAccess obligations;
    private final PaymentRepository payments;

    SimulationResultService(JdbcTemplate jdbc, ObligationLinkAccess obligations, PaymentRepository payments) {
        this.jdbc = jdbc;
        this.obligations = obligations;
        this.payments = payments;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Disposition deliver(Delivery delivery) {
        long owner = delivery.owner(), attempt = delivery.attempt();
        var receivedAt = payments.now();
        long obligation = jdbc.queryForObject("select obligation_id from payment_attempt where collector_id=? and id=?",
                Long.class, owner, attempt);
        if (!obligations.lockOwned(owner, obligation, true)) throw new IllegalStateException("Missing result obligation");
        var original = jdbc.queryForObject("""
                select a.*, null::bigint as accepted_payment_id from payment_attempt a
                where collector_id=? and obligation_id=? and id=? for update
                """, AttemptService::view, owner, obligation, attempt);
        var eligibility = obligations.eligibility(owner, obligation);
        Result received = delivery.received();
        boolean duplicate = jdbc.queryForObject("""
                select exists(select 1 from result_delivery where collector_id=? and attempt_id=? and result_id=? and received_outcome=?)
                """, Boolean.class, owner, attempt, received.id(), received.outcome().name());
        boolean previousIdentity = jdbc.queryForObject("""
                select exists(select 1 from result_delivery where collector_id=? and attempt_id=? and result_id=?)
                """, Boolean.class, owner, attempt, received.id());
        var now = payments.now();
        boolean pending = "PENDING".equals(original.status());
        boolean expired = AttemptService.deadlineReached(now, original.deadlineAt());
        Classification classification;
        if (duplicate) classification = DUPLICATE;
        else if (!received.equals(delivery.canonical()) || previousIdentity) classification = CONFLICTING;
        else if (!pending || expired) classification = LATE;
        else classification = FIRST;
        if (pending && classification == DUPLICATE) throw new IllegalStateException("Pending attempt has committed delivery");

        Disposition disposition;
        String failure = null;
        if (!pending) {
            disposition = PRESERVED_TERMINAL;
        } else if (expired) {
            disposition = TIMED_OUT;
            failure = "TIMEOUT";
        } else if (received.outcome() == Outcome.FAILURE) {
            disposition = ACCEPTED_FAILURE;
            failure = "SIMULATED_FAILURE";
        } else if (eligibility == ObligationLinkAccess.Eligibility.PAID) {
            disposition = REJECTED_PAID;
            failure = "ALREADY_PAID";
        } else if (eligibility == ObligationLinkAccess.Eligibility.CANCELLED) {
            disposition = REJECTED_CANCELLED;
            failure = "OBLIGATION_CANCELLED";
        } else if (eligibility == ObligationLinkAccess.Eligibility.PAYABLE) {
            disposition = ACCEPTED_SUCCESS;
            payments.insertSimulated(owner, obligation, attempt, payments.issuedAmount(owner, obligation).orElseThrow(), now);
        } else {
            throw new IllegalStateException("Missing result eligibility");
        }
        if (pending && jdbc.update("""
                update payment_attempt set status=?, resolved_at=?, failure_reason=?
                where collector_id=? and obligation_id=? and id=? and status='PENDING'
                """, failure == null ? "SUCCEEDED" : "FAILED", Timestamp.from(now), failure, owner, obligation, attempt) != 1)
            throw new IllegalStateException("Unexpected result transition");
        jdbc.update("""
                insert into result_delivery(collector_id,attempt_id,result_id,received_outcome,classification,disposition,
                    reason_code,received_at,processed_at) values (?,?,?,?,?,?,?,?,?)
                """, owner, attempt, received.id(), received.outcome().name(), classification.name(), disposition.name(),
                failure, Timestamp.from(receivedAt), Timestamp.from(now));
        return disposition;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(long owner, long obligation, long attempt, int page, int size) {
        if (!jdbc.queryForObject("select exists(select 1 from payment_attempt where collector_id=? and obligation_id=? and id=?)",
                Boolean.class, owner, obligation, attempt)) throw new ManualPayments.Rejection(ManualPayments.Reason.RESOURCE_NOT_FOUND);
        var items = jdbc.query("""
                select * from result_delivery where collector_id=? and attempt_id=?
                order by processed_at desc,id desc limit ? offset ?
                """, (r,n) -> new Occurrence(r.getString("id"), r.getString("attempt_id"), r.getObject("result_id", UUID.class),
                Outcome.valueOf(r.getString("received_outcome")), Classification.valueOf(r.getString("classification")),
                Disposition.valueOf(r.getString("disposition")), r.getString("reason_code"),
                r.getTimestamp("received_at").toInstant(), r.getTimestamp("processed_at").toInstant()), owner, attempt, size, (long)page*size);
        String total = jdbc.queryForObject("select count(*) from result_delivery where collector_id=? and attempt_id=?", String.class, owner, attempt);
        return new Page(items, page, size, total);
    }
}
