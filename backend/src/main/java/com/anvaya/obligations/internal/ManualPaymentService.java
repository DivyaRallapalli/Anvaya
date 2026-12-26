package com.anvaya.obligations.internal;

import com.anvaya.obligations.api.ManualPayments;
import com.anvaya.obligations.api.ObligationLinkAccess;
import com.anvaya.obligations.api.ObligationReads.Payment;
import com.anvaya.validation.TextPolicy;
import java.time.ZoneId;
import java.sql.SQLException;
import java.util.Set;
import org.postgresql.util.PSQLException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static com.anvaya.obligations.api.ManualPayments.Reason.*;

@Service
class ManualPaymentService implements ManualPayments {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Set<String> COLLISIONS = Set.of("uq_manual_request", "uq_active_payment", "uq_active_upi_reference");
    private final PaymentRepository payments;
    private final ObligationLinkAccess obligations;
    private final TransactionTemplate transaction;

    ManualPaymentService(PaymentRepository payments, ObligationLinkAccess obligations, PlatformTransactionManager manager) {
        this.payments = payments;
        this.obligations = obligations;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public Result confirm(long owner, long obligation, Command input) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Manual confirmation requires an independent transaction boundary");
        Command command = canonical(input);
        // A failed insert aborts PostgreSQL's transaction. Only re-enter after rollback.
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                return transaction.execute(status -> confirmLocked(owner, obligation, command));
            } catch (RuntimeException failure) {
                String constraint = uniqueConstraint(failure);
                if (constraint != null && COLLISIONS.contains(constraint)) {
                    return transaction.execute(status -> resolveCollision(owner, obligation, command, constraint));
                }
                if (!retryable(failure)) throw failure;
            }
        }
        throw new Rejection(TEMPORARY_FAILURE);
    }

    private Result resolveCollision(long owner, long obligation, Command command, String constraint) {
        lock(owner, obligation);
        var prior = payments.byRequest(owner, command.manualRequestId());
        if (prior.isPresent()) return replay(prior.get(), owner, obligation, command);
        if ("uq_active_upi_reference".equals(constraint)) throw new Rejection(DUPLICATE_UPI_REFERENCE);
        if ("uq_active_payment".equals(constraint)) throw new Rejection(ALREADY_PAID);
        // The durable request index includes reversed records, so a missing winner is unexpected.
        throw new Rejection(TEMPORARY_FAILURE);
    }

    private Result confirmLocked(long owner, long obligation, Command command) {
        long amount = lock(owner, obligation);
        var prior = payments.byRequest(owner, command.manualRequestId());
        if (prior.isPresent()) return replay(prior.get(), owner, obligation, command);
        requirePayable(owner, obligation);
        if (amount != command.amountPaise()) throw new Rejection(FULL_AMOUNT_REQUIRED);
        var now = payments.now();
        if (command.paymentDate().isAfter(now.atZone(IST).toLocalDate())
                || command.channel() == Channel.MANUAL_CASH && command.externalUpiReference() != null)
            throw new Rejection(INVALID_PAYMENT_FIELDS);
        return new Result(payments.insert(owner, obligation, command, now).view(), false);
    }

    private long lock(long owner, long obligation) {
        if (!obligations.lockOwned(owner, obligation, true)) throw new Rejection(RESOURCE_NOT_FOUND);
        return requireIssued(owner, obligation);
    }

    private long requireIssued(long owner, long obligation) {
        return payments.issuedAmount(owner, obligation).orElseThrow(() -> new Rejection(RESOURCE_NOT_FOUND));
    }

    private void requirePayable(long owner, long obligation) {
        switch (obligations.eligibility(owner, obligation)) {
            case PAID -> throw new Rejection(ALREADY_PAID);
            case CANCELLED -> throw new Rejection(OBLIGATION_CANCELLED);
            case MISSING -> throw new Rejection(RESOURCE_NOT_FOUND);
            case PAYABLE -> { }
        }
    }

    private static Result replay(PaymentRecord previous, long owner, long obligation, Command command) {
        if (!previous.matches(owner, obligation, command)) throw new Rejection(MANUAL_REQUEST_CONFLICT);
        return new Result(previous.view(), true);
    }

    static Command canonical(Command input) {
        if (input.manualRequestId() == null || input.channel() == null || input.amountPaise() <= 0
                || input.paymentDate() == null || input.paymentDate().getYear() < 1 || input.paymentDate().getYear() > 9999)
            throw new Rejection(INVALID_PAYMENT_FIELDS);
        String reference = input.externalUpiReference();
        if (reference != null) {
            reference = TextPolicy.trim(reference);
            if (reference.codePointCount(0, reference.length()) > 256
                    || reference.codePoints().anyMatch(cp -> cp == 0 || cp >= 0xD800 && cp <= 0xDFFF))
                throw new Rejection(INVALID_PAYMENT_FIELDS);
            if (reference.isEmpty()) reference = null;
        }
        return new Command(input.manualRequestId(), input.channel(), input.amountPaise(), input.paymentDate(), reference);
    }

    private static String uniqueConstraint(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException sql && "23505".equals(sql.getSQLState()) && sql.getServerErrorMessage() != null)
                return sql.getServerErrorMessage().getConstraint();
        }
        return null;
    }

    private static boolean retryable(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null && Set.of("40P01", "40001", "55P03").contains(sql.getSQLState())) return true;
        }
        return false;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(long owner, long obligation, int page, int size) {
        requireIssued(owner, obligation);
        return new Page(payments.list(owner, obligation, page, size).stream().map(PaymentRecord::view).toList(),
                page, size, payments.count(owner, obligation));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Payment get(long owner, long obligation, long payment) {
        requireIssued(owner, obligation);
        return payments.get(owner, obligation, payment).map(PaymentRecord::view)
                .orElseThrow(() -> new Rejection(RESOURCE_NOT_FOUND));
    }
}
