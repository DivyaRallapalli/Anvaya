package com.anvaya.obligations.internal;

import com.anvaya.obligations.api.ManualPayments.Command;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PaymentRepository {
    private final JdbcTemplate jdbc;
    PaymentRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Optional<Long> issuedAmount(long owner, long obligation) {
        return jdbc.queryForList("""
                select c.amount_paise from payment_obligation o
                join collection_cycle c on c.collector_id=o.collector_id and c.id=o.cycle_id
                where o.collector_id=? and o.id=? and c.activated_at is not null
                """, Long.class, owner, obligation).stream().findFirst();
    }

    Optional<PaymentRecord> byRequest(long owner, UUID request) {
        return jdbc.query("""
                select * from payment_record where collector_id=? and manual_request_id=?
                """, PaymentRepository::map, owner, request).stream().findFirst();
    }

    Optional<PaymentRecord> get(long owner, long obligation, long payment) {
        return jdbc.query("""
                select * from payment_record where collector_id=? and obligation_id=? and id=?
                """, PaymentRepository::map, owner, obligation, payment).stream().findFirst();
    }

    Optional<PaymentRecord> lock(long owner, long obligation, long payment) {
        return jdbc.query("""
                select * from payment_record where collector_id=? and obligation_id=? and id=? for update
                """, PaymentRepository::map, owner, obligation, payment).stream().findFirst();
    }

    PaymentRecord reverse(long owner, long obligation, long payment, String reason, Instant now) {
        return jdbc.queryForObject("""
                update payment_record set reversed_by=?, reversed_at=?, reversal_reason=?
                where collector_id=? and obligation_id=? and id=? and reversed_at is null
                    and channel in ('MANUAL_CASH','MANUAL_UPI') returning *
                """, PaymentRepository::map, owner, Timestamp.from(now), reason, owner, obligation, payment);
    }

    void cancel(long owner, long obligation, String reason, Instant now) {
        int updated = jdbc.update("""
                update payment_obligation set cancelled_by=?, cancelled_at=?, cancellation_reason=?
                where collector_id=? and id=? and cancelled_at is null
                """, owner, Timestamp.from(now), reason, owner, obligation);
        if (updated != 1) throw new IllegalStateException("Owned locked obligation could not be cancelled");
    }

    Optional<PaymentRecord> active(long owner, long obligation) {
        return jdbc.query("""
                select * from payment_record where collector_id=? and obligation_id=? and reversed_at is null
                """, PaymentRepository::map, owner, obligation).stream().findFirst();
    }

    List<PaymentRecord> list(long owner, long obligation, int page, int size) {
        return jdbc.query("""
                select * from payment_record where collector_id=? and obligation_id=?
                order by recorded_at desc,id desc limit ? offset ?
                """, PaymentRepository::map, owner, obligation, size, (long) page * size);
    }

    String count(long owner, long obligation) {
        return jdbc.queryForObject("""
                select count(*) from payment_record where collector_id=? and obligation_id=?
                """, String.class, owner, obligation);
    }

    Instant now() {
        return jdbc.queryForObject("select clock_timestamp()", Timestamp.class).toInstant();
    }

    PaymentRecord insert(long owner, long obligation, Command command, Instant recordedAt) {
        return jdbc.queryForObject("""
                insert into payment_record(collector_id,obligation_id,channel,amount_paise,manual_request_id,
                    payment_date,external_upi_reference,recorded_by,recorded_at)
                values (?,?,?,?,?,?,?,?,?) returning *
                """, PaymentRepository::map, owner, obligation, command.channel().name(), command.amountPaise(),
                command.manualRequestId(), command.paymentDate(), command.externalUpiReference(), owner, Timestamp.from(recordedAt));
    }

    void insertSimulated(long owner, long obligation, long attempt, long amount, Instant now) {
        jdbc.update("""
                insert into payment_record(collector_id,obligation_id,channel,amount_paise,attempt_id,simulated_reference,recorded_at)
                values (?,?,'SIMULATED',?,?,?,?)
                """, owner, obligation, amount, attempt, UUID.randomUUID(), Timestamp.from(now));
    }

    private static PaymentRecord map(ResultSet rs, int row) throws SQLException {
        return new PaymentRecord(rs.getLong("id"), rs.getLong("collector_id"), rs.getLong("obligation_id"),
                rs.getString("channel"), rs.getLong("amount_paise"), rs.getObject("attempt_id", Long.class),
                rs.getObject("simulated_reference", UUID.class), rs.getObject("manual_request_id", UUID.class),
                rs.getObject("payment_date", LocalDate.class), rs.getString("external_upi_reference"),
                rs.getObject("recorded_by", Long.class), rs.getTimestamp("recorded_at").toInstant(),
                rs.getObject("reversed_by", Long.class), instant(rs.getTimestamp("reversed_at")), rs.getString("reversal_reason"));
    }

    private static Instant instant(Timestamp value) { return value == null ? null : value.toInstant(); }
}
