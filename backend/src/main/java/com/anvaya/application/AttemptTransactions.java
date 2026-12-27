package com.anvaya.application;

import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.postgresql.util.PSQLException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.anvaya.links.api.LinkAccess;

@Component
public class AttemptTransactions {
    private final TransactionTemplate transaction;
    private static final Set<String> RETRY_CONSTRAINTS = Set.of("uq_pending_attempt", "uq_attempt_number", "uq_work_result");

    public AttemptTransactions(PlatformTransactionManager manager) {
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public <T> T execute(Supplier<T> operation) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Attempt retry requires an independent transaction");
        for (int index = 0; index < 3; index++) {
            try {
                return transaction.execute(status -> operation.get());
            } catch (RuntimeException failure) {
                if (!retryable(failure)) throw failure;
                if (index < 2) {
                    try { Thread.sleep(ThreadLocalRandom.current().nextLong(5, 25)); }
                    catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        throw new LinkAccess.Rejection(LinkAccess.Reason.TEMPORARY_FAILURE);
    }

    private static boolean retryable(Throwable failure) {
        if (failure instanceof LinkAccess.Rejection rejected)
            return rejected.reason() == LinkAccess.Reason.TEMPORARY_FAILURE;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                String state = sql.getSQLState();
                if ("40P01".equals(state) || "40001".equals(state) || "55P03".equals(state)) return true;
                if ("23505".equals(sql.getSQLState()) && sql instanceof PSQLException postgres
                        && postgres.getServerErrorMessage() != null)
                    return RETRY_CONSTRAINTS.contains(postgres.getServerErrorMessage().getConstraint());
            }
        }
        return false;
    }
}
