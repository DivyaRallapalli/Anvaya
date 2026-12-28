package com.anvaya.obligations.internal;

import com.anvaya.obligations.api.ObligationReads;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class ObligationReadService implements ObligationReads {
    private static final String FACTS = """
        select o.*, c.amount_paise, c.due_date, c.title as collection_title, p.amount_paise as paid_amount,
            case when o.cancelled_at is not null then 'CANCELLED'
                 when p.id is not null then 'PAID'
                 when c.due_date < :today then 'OVERDUE' else 'OUTSTANDING' end as status
        from payment_obligation o
        join collection_cycle c on c.collector_id=o.collector_id and c.id=o.cycle_id
        left join payment_record p on p.collector_id=o.collector_id and p.obligation_id=o.id
            and p.reversed_at is null
        where o.collector_id=:owner and c.activated_at is not null
        """;
    private final JdbcClient jdbc;
    private final PaymentRepository payments;
    ObligationReadService(JdbcClient jdbc, PaymentRepository payments) { this.jdbc = jdbc; this.payments = payments; }

    public AsOf asOf() {
        Instant instant = jdbc.sql("select clock_timestamp()").query((r,n) -> instant(r,1)).single();
        return new AsOf(instant, instant.atZone(ZoneId.of("Asia/Kolkata")).toLocalDate());
    }

    public Summary summary(long owner, long cycle, LocalDate date) {
        return jdbc.sql("""
            with facts as (%s and o.cycle_id=:cycle)
            select coalesce(sum(amount_paise) filter (where status <> 'CANCELLED'),0) expected,
                coalesce(sum(paid_amount) filter (where status='PAID'),0) collected,
                coalesce(sum(amount_paise) filter (where status in ('OUTSTANDING','OVERDUE')),0) outstanding,
                coalesce(sum(amount_paise) filter (where status='OVERDUE'),0) overdue,
                coalesce(sum(amount_paise) filter (where status='CANCELLED'),0) cancelled,
                count(*) filter (where status='PAID') paid_count,
                count(*) filter (where status='OUTSTANDING') outstanding_count,
                count(*) filter (where status='OVERDUE') overdue_count,
                count(*) filter (where status='CANCELLED') cancelled_count
            from facts
            """.formatted(FACTS)).param("owner",owner).param("cycle",cycle).param("today",date)
            .query((r,n) -> {
                BigDecimal expected = r.getBigDecimal("expected");
                BigDecimal collected = r.getBigDecimal("collected");
                String completion = expected.signum()==0 ? null :
                    collected.multiply(BigDecimal.valueOf(100)).divide(expected,2,RoundingMode.HALF_UP).toPlainString();
                return new Summary(new Totals(expected.toPlainString(), collected.toPlainString(),
                    r.getString("outstanding"), r.getString("overdue"), r.getString("cancelled"), completion),
                    new Counts(r.getInt("paid_count"), r.getInt("outstanding_count"), r.getInt("overdue_count"), r.getInt("cancelled_count")));
            }).single();
    }

    public Page list(long owner, long cycle, int page, int size, String status, LocalDate date) {
        String filtered = "with facts as (" + FACTS + " and o.cycle_id=:cycle) select * from facts"
                + (status == null ? "" : " where status=:status");
        var query = jdbc.sql(filtered + " order by id limit :size offset :offset")
                .param("owner",owner).param("cycle",cycle).param("today",date)
                .param("size",size).param("offset",(long)page*size);
        var count = jdbc.sql("select count(*) from (" + filtered + ") x")
                .param("owner",owner).param("cycle",cycle).param("today",date);
        if (status != null) { query.param("status",status); count.param("status",status); }
        return new Page(query.query((r,n) -> obligation(r)).list(), page, size, count.query(String.class).single());
    }

    public Optional<Detail> detail(long owner, long obligation, LocalDate date) {
        return jdbc.sql(FACTS + " and o.id=:id").param("owner",owner).param("id",obligation).param("today",date)
                .query((r,n) -> obligation(r)).optional().map(item -> {
                    var payment = payments.active(owner, obligation).map(PaymentRecord::view).orElse(null);
                    var attempt = jdbc.sql("""
                        select a.*, p.id as accepted_payment_id from payment_attempt a
                        left join payment_record p on p.collector_id=a.collector_id and p.obligation_id=a.obligation_id and p.attempt_id=a.id
                        where a.collector_id=:owner and a.obligation_id=:id order by a.attempt_number desc limit 1
                        """).param("owner",owner).param("id",obligation).query((r,n) -> new Attempt(
                        r.getString("id"),item.id(),r.getInt("attempt_number"),r.getString("status"),
                        instant(r,"initiated_at"),instant(r,"deadline_at"),instant(r,"resolved_at"),
                        r.getString("failure_reason"),r.getString("accepted_payment_id"))).optional().orElse(null);
                    return new Detail(item,payment,attempt);
                });
    }

    /** Issued collection terms are immutable. Caller holds the owned obligation lock. */
    public Optional<ReminderTerms> reminderTerms(long owner, long obligation) {
        return jdbc.sql("""
                select c.title, c.amount_paise, c.due_date
                from payment_obligation o
                join collection_cycle c on c.collector_id=o.collector_id and c.id=o.cycle_id
                where o.collector_id=:owner and o.id=:id and c.activated_at is not null
                """).param("owner", owner).param("id", obligation)
                .query((r,n) -> new ReminderTerms(r.getString("title"), r.getString("amount_paise"),
                        r.getObject("due_date", LocalDate.class))).optional();
    }

    /** Caller holds the obligation and exact valid link locks. Read only payer-visible facts. */
    public Optional<GuestRequest> guest(long owner, long obligation) {
        return jdbc.sql("""
            with facts as (%s and o.id=:id)
            select f.participant_name_at_issue, f.collection_title, f.amount_paise, f.due_date,
                f.status as obligation_status, c.display_name, a.attempt_number, a.status as attempt_status,
                a.initiated_at, a.deadline_at, a.resolved_at, a.failure_reason
            from facts f join collector c on c.id=f.collector_id
            left join lateral (
                select attempt_number,status,initiated_at,deadline_at,resolved_at,failure_reason
                from payment_attempt where collector_id=f.collector_id and obligation_id=f.id
                order by attempt_number desc limit 1
            ) a on true
            """.formatted(FACTS)).param("owner", owner).param("id", obligation).param("today", asOf().date())
            .query((r,n) -> {
                String status = r.getString("obligation_status");
                GuestAttempt attempt = r.getString("attempt_status") == null ? null :
                        new GuestAttempt(r.getInt("attempt_number"), r.getString("attempt_status"),
                                instant(r,"initiated_at"), instant(r,"deadline_at"),
                                instant(r,"resolved_at"), r.getString("failure_reason"));
                boolean pending = attempt != null && attempt.status().equals("PENDING");
                return new GuestRequest(r.getString("display_name"), shortLabel(r.getString("participant_name_at_issue")),
                        r.getString("collection_title"), r.getString("amount_paise"), "INR",
                        r.getObject("due_date",LocalDate.class), status,
                        (attempt == null || "FAILED".equals(attempt.status()) && attempt.attemptNumber() < Integer.MAX_VALUE)
                                && (status.equals("OUTSTANDING") || status.equals("OVERDUE")),
                        attempt, pending ? 3 : null);
            }).optional();
    }

    private static String shortLabel(String name) {
        String label = java.util.Arrays.stream(name.split("(?U)\\s+"))
                .filter(part -> !part.isEmpty() && Character.isLetter(part.codePointAt(0)))
                .limit(2)
                .map(part -> new String(Character.toChars(part.codePointAt(0))) + ".")
                .collect(java.util.stream.Collectors.joining(" "));
        return label.isEmpty() ? "Participant" : label;
    }

    private static Obligation obligation(ResultSet r) throws SQLException {
        Instant cancelled = instant(r,"cancelled_at");
        return new Obligation(r.getString("id"),r.getString("cycle_id"),r.getString("participant_id"),
            r.getString("participant_name_at_issue"),r.getString("amount_paise"),"INR",r.getObject("due_date",LocalDate.class),
            r.getString("status"),instant(r,"issued_at"),cancelled==null ? null :
            new Cancellation(cancelled,r.getString("cancelled_by"),r.getString("cancellation_reason")));
    }
    private static Instant instant(ResultSet r,String column) throws SQLException {
        var timestamp = r.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
    private static Instant instant(ResultSet r,int column) throws SQLException { return r.getTimestamp(column).toInstant(); }
}
