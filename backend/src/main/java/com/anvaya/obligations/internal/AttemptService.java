package com.anvaya.obligations.internal;

import com.anvaya.obligations.api.Attempts;
import com.anvaya.obligations.api.ObligationReads.Attempt;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class AttemptService implements Attempts {
    private static final String PROJECTION = """
            select a.*, p.id as accepted_payment_id from payment_attempt a
            left join payment_record p on p.collector_id=a.collector_id
              and p.obligation_id=a.obligation_id and p.attempt_id=a.id
            where a.collector_id=? and a.obligation_id=?
            """;
    private final JdbcTemplate jdbc;
    private final com.anvaya.obligations.api.ObligationLinkAccess obligations;

    AttemptService(JdbcTemplate jdbc, com.anvaya.obligations.api.ObligationLinkAccess obligations) {
        this.jdbc = jdbc;
        this.obligations = obligations;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Decision resolveLatest(long owner, long obligation) {
        var latest = jdbc.query(PROJECTION + " order by a.attempt_number desc limit 1 for update of a",
                AttemptService::view, owner, obligation).stream().findFirst().orElse(null);
        obligations.eligibility(owner, obligation);
        Instant time = now();
        return new Decision(resolve(owner, obligation, latest, time), time);
    }

    private Instant now() {
        return jdbc.queryForObject("select clock_timestamp()", OffsetDateTime.class).toInstant();
    }

    private Attempt resolve(long owner, long obligation, Attempt attempt, Instant time) {
        if (attempt == null || !"PENDING".equals(attempt.status()) || !deadlineReached(time, attempt.deadlineAt()))
            return attempt;
        int changed = jdbc.update("""
                update payment_attempt set status='FAILED', failure_reason='TIMEOUT', resolved_at=?
                where collector_id=? and obligation_id=? and id=? and status='PENDING' and deadline_at<=?
                """, sqlTime(time), owner, obligation, Long.parseLong(attempt.id()), sqlTime(time));
        if (changed != 1) throw new IllegalStateException("Unexpected timeout transition");
        return new Attempt(attempt.id(), attempt.obligationId(), attempt.attemptNumber(), "FAILED",
                attempt.initiatedAt(), attempt.deadlineAt(), time, "TIMEOUT", null);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Attempt create(long owner, long obligation, long link, int number, Instant time) {
        Instant deadline = time.plusSeconds(300);
        long id = jdbc.queryForObject("""
                insert into payment_attempt(collector_id,obligation_id,initiating_link_id,attempt_number,initiated_at,deadline_at)
                values (?,?,?,?,?,?) returning id
                """, Long.class, owner, obligation, link, number, sqlTime(time), sqlTime(deadline));
        return new Attempt(Long.toString(id), Long.toString(obligation), number, "PENDING", time, deadline, null, null, null);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Page list(long owner, long obligation, int page, int size) {
        var items = jdbc.query(PROJECTION + " order by a.attempt_number desc limit ? offset ?",
                AttemptService::view, owner, obligation, size, (long) page * size);
        String total = jdbc.queryForObject("select count(*) from payment_attempt where collector_id=? and obligation_id=?",
                String.class, owner, obligation);
        return new Page(items, page, size, total);
    }

    @Override
    public List<Candidate> expiredCandidates(int limit) {
        return jdbc.query("""
                select collector_id,obligation_id,id from payment_attempt
                where status='PENDING' and deadline_at<=statement_timestamp()
                order by deadline_at,id limit ?
                """, (r,n) -> new Candidate(r.getLong(1), r.getLong(2), r.getLong(3)), limit);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void resolveCandidate(Candidate candidate) {
        long owner = candidate.owner(), obligation = candidate.obligation();
        if (!obligations.lockOwned(owner, obligation, true)) return;
        var original = jdbc.query(PROJECTION + " and a.id=? for update of a",
                AttemptService::view, owner, obligation, candidate.attemptId()).stream().findFirst().orElse(null);
        obligations.eligibility(owner, obligation);
        resolve(owner, obligation, original, now());
    }

    static Attempt view(ResultSet r, int row) throws SQLException {
        return new Attempt(r.getString("id"), r.getString("obligation_id"), r.getInt("attempt_number"),
                r.getString("status"), instant(r,"initiated_at"), instant(r,"deadline_at"),
                instant(r,"resolved_at"), r.getString("failure_reason"), r.getString("accepted_payment_id"));
    }

    static boolean deadlineReached(Instant time, Instant deadline) {
        return !time.isBefore(deadline);
    }

    private static Instant instant(ResultSet r, String column) throws SQLException {
        var value = r.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime sqlTime(Instant time) {
        return time.atOffset(ZoneOffset.UTC);
    }
}
