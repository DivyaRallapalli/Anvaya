package com.anvaya.links.internal;

import com.anvaya.links.api.LinkAccess;
import com.anvaya.obligations.api.ObligationLinkAccess;
import java.security.MessageDigest;
import java.time.Duration;
import com.anvaya.security.RateLimits;
import org.springframework.beans.factory.annotation.Value;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static com.anvaya.links.api.LinkAccess.Reason.*;

@Service
class LinkService implements LinkAccess {
    private final LinkRepository links;
    private final ObligationLinkAccess obligations;
    private final LinkCrypto crypto;
    private final LinkConfiguration.LinkOrigin origin;
    private final TransactionTemplate transaction;
    private final RateLimits limits;
    private final int regenerationLimit;
    private final Duration regenerationWindow;

    LinkService(LinkRepository links, ObligationLinkAccess obligations, LinkCrypto crypto,
                LinkConfiguration.LinkOrigin origin, PlatformTransactionManager transactions,
                RateLimits limits, @Value("${anvaya.security.link-regeneration-limit:5}") int regenerationLimit,
                @Value("${anvaya.security.link-regeneration-window:1m}") Duration regenerationWindow) {
        this.links = links;
        this.obligations = obligations;
        this.crypto = crypto;
        this.origin = origin;
        this.limits = limits;
        this.regenerationLimit = regenerationLimit;
        this.regenerationWindow = regenerationWindow;
        transaction = new TransactionTemplate(transactions);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public <T> T retryLinkTransaction(Supplier<T> activation) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Link retry requires an outer transaction boundary");
        return executeRetried(activation);
    }

    private <T> T executeRetried(Supplier<T> operation) {
        Reason retryReason = DIGEST_COLLISION;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                return transaction.execute(status -> operation.get());
            } catch (Rejection failure) {
                retryReason = failure.reason();
                if (retryReason != DIGEST_COLLISION && retryReason != TEMPORARY_FAILURE) throw failure;
            } catch (RuntimeException failure) {
                if (!retryable(failure)) throw failure;
                retryReason = TEMPORARY_FAILURE;
            }
            if (retryReason == TEMPORARY_FAILURE && attempt < 2) {
                try {
                    Thread.sleep(ThreadLocalRandom.current().nextLong(5, 25));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new Rejection(TEMPORARY_FAILURE);
                }
            }
        }
        throw new Rejection(retryReason == DIGEST_COLLISION ? LINK_CREDENTIAL_UNAVAILABLE : retryReason);
    }

    private static boolean retryable(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                String state = sql.getSQLState();
                if ("40P01".equals(state) || "40001".equals(state) || "55P03".equals(state)) return true;
            }
        }
        return false;
    }

    private static Rejection storageFailure(DataAccessException failure) {
        return new Rejection(retryable(failure) ? TEMPORARY_FAILURE : LINK_CREDENTIAL_UNAVAILABLE);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, isolation = Isolation.READ_COMMITTED)
    public long issueInitial(long owner, long obligation) {
        Integer isolation = TransactionSynchronizationManager.getCurrentTransactionIsolationLevel();
        if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || (isolation != null && isolation != TransactionDefinition.ISOLATION_READ_COMMITTED))
            throw new IllegalStateException("Initial link issuance requires a READ COMMITTED write transaction");
        try {
            if (!obligations.lockOwned(owner, obligation, true)) throw new Rejection(RESOURCE_NOT_FOUND);
            if (!obligations.isPayable(owner, obligation)) throw new Rejection(INELIGIBLE);
            byte[] token = crypto.generate();
            try {
                byte[] digest = LinkCrypto.digest(token);
                return links.insertInitial(owner, obligation, digest,
                                crypto.encrypt(owner, obligation, digest, token), crypto.activeId())
                        .orElseThrow(() -> new Rejection(DIGEST_COLLISION));
            } finally {
                Arrays.fill(token, (byte) 0);
            }
        } catch (DataAccessException failure) {
            throw storageFailure(failure);
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isInitial(Scope scope) {
        return links.isInitial(scope);
    }

    @Override
    public Optional<Scope> discover(String token) {
        byte[] raw = LinkCrypto.parse(token);
        if (raw == null) return Optional.empty();
        try {
            return links.discover(LinkCrypto.digest(raw));
        } catch (DataAccessException failure) {
            throw storageFailure(failure);
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean matches(Scope scope, String token) {
        return matchesLocked(scope, token, false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean matchesForUpdate(Scope scope, String token) {
        return matchesLocked(scope, token, true);
    }

    private boolean matchesLocked(Scope scope, String token, boolean write) {
        byte[] raw = LinkCrypto.parse(token);
        if (raw == null) return false;
        try {
            return locked(scope, write).filter(PaymentLink::valid)
                    .filter(link -> MessageDigest.isEqual(link.digest(), LinkCrypto.digest(raw))).isPresent();
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public String recoverShareUrl(Scope scope) {
        PaymentLink link = locked(scope, false).filter(PaymentLink::valid)
                .orElseThrow(() -> new Rejection(RESOURCE_NOT_FOUND));
        byte[] token = decrypt(link);
        try {
            return origin.shareUrl(token);
        } finally {
            Arrays.fill(token, (byte) 0);
        }
    }

    private Optional<PaymentLink> locked(Scope scope, boolean write) {
        try {
            if (!obligations.lockOwned(scope.collectorId(), scope.obligationId(), write)) return Optional.empty();
            return links.lock(scope, write);
        } catch (DataAccessException failure) {
            throw storageFailure(failure);
        }
    }

    private byte[] decrypt(PaymentLink link) {
        return crypto.decrypt(link.scope().collectorId(), link.scope().obligationId(),
                link.digest(), link.keyId(), link.ciphertext());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Link reminderLink(long owner, long obligation, Long reviewedLinkId) {
        if (!obligations.lockOwned(owner, obligation, false)) throw new Rejection(RESOURCE_NOT_FOUND);
        Scope latest = links.latest(owner, obligation).orElseThrow(() -> new Rejection(PAYMENT_LINK_NOT_VALID));
        Scope reviewed = reviewedLinkId == null ? latest : new Scope(owner, obligation, reviewedLinkId);
        PaymentLink link = links.lock(reviewed, false).orElseThrow(() -> new Rejection(RESOURCE_NOT_FOUND));
        if (!reviewed.equals(latest)) throw new Rejection(STALE_PAYMENT_LINK);
        if (!link.valid()) throw new Rejection(PAYMENT_LINK_NOT_VALID);
        return view(link);
    }

    @Override
    public Link latest(long owner, long obligation) {
        return executeRetried(() -> {
            if (!obligations.lockOwned(owner, obligation, false)) throw new Rejection(RESOURCE_NOT_FOUND);
            Scope scope = links.latest(owner, obligation).orElseThrow(() -> new Rejection(RESOURCE_NOT_FOUND));
            return view(links.lock(scope, false).orElseThrow(() -> new Rejection(RESOURCE_NOT_FOUND)));
        });
    }

    @Override
    public Link revoke(Scope scope) {
        return executeRetried(() -> {
            PaymentLink link = locked(scope, true).orElseThrow(() -> new Rejection(RESOURCE_NOT_FOUND));
            if (link.valid()) links.revoke(scope);
            return view(links.lock(scope, true).orElseThrow(() -> new Rejection(RESOURCE_NOT_FOUND)));
        });
    }

    @Override
    public Link regenerate(Scope predecessor) {
        return executeRetried(() -> {
            PaymentLink old = locked(predecessor, true).orElseThrow(() -> new Rejection(RESOURCE_NOT_FOUND));
            long owner = predecessor.collectorId(), obligation = predecessor.obligationId();
            limits.consume("link-regeneration:" + owner + ":" + obligation, regenerationLimit, regenerationWindow);
            if (links.latest(owner, obligation).filter(predecessor::equals).isEmpty())
                throw new Rejection(STALE_PAYMENT_LINK);
            switch (obligations.eligibility(owner, obligation)) {
                case MISSING -> throw new Rejection(RESOURCE_NOT_FOUND);
                case CANCELLED -> throw new Rejection(OBLIGATION_CANCELLED);
                case PAID -> throw new Rejection(ALREADY_PAID);
                case PAYABLE -> { }
            }
            if (old.valid()) links.revoke(predecessor);
            byte[] token = crypto.generate();
            try {
                byte[] digest = LinkCrypto.digest(token);
                long id = links.insert(owner, obligation, predecessor.linkId(), digest,
                        crypto.encrypt(owner, obligation, digest, token), crypto.activeId())
                        .orElseThrow(() -> new Rejection(DIGEST_COLLISION));
                return view(links.lock(new Scope(owner, obligation, id), true)
                        .orElseThrow(() -> new Rejection(LINK_CREDENTIAL_UNAVAILABLE)));
            } finally {
                Arrays.fill(token, (byte) 0);
            }
        });
    }

    private Link view(PaymentLink link) {
        String shareUrl = null;
        if (link.valid()) {
            byte[] token = decrypt(link);
            try { shareUrl = origin.shareUrl(token); }
            finally { Arrays.fill(token, (byte) 0); }
        }
        return new Link(Long.toString(link.scope().linkId()), Long.toString(link.scope().obligationId()),
                link.valid() ? "VALID" : "REVOKED",
                link.previousLinkId() == null ? null : link.previousLinkId().toString(),
                link.issuedAt(), link.revokedAt(), shareUrl);
    }

    /** Operator command only. Each candidate has an independent, resumable transaction. */
    long rotateBatch(int limit) {
        if (limit < 1 || limit > 100 || TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalArgumentException("Invalid rotation batch");
        try {
            // Verify custody of every referenced key before attempting a batch.
            activeEnvelopeCounts();
            long rotated = 0;
            for (Scope scope : links.rotationCandidates(crypto.activeId(), limit)) {
                if (Boolean.TRUE.equals(executeRetried(() -> rotate(scope)))) rotated++;
            }
            return rotated;
        } catch (DataAccessException failure) {
            throw storageFailure(failure);
        }
    }

    Map<String, Long> activeEnvelopeCounts() {
        try {
            var counts = links.activeEnvelopeCounts();
            if (counts.keySet().stream().anyMatch(id -> !crypto.hasKey(id))) throw LinkCrypto.unavailable();
            return counts;
        } catch (DataAccessException failure) {
            throw storageFailure(failure);
        }
    }

    long remaining() {
        try {
            return links.remaining(crypto.activeId());
        } catch (DataAccessException failure) {
            throw storageFailure(failure);
        }
    }

    private boolean rotate(Scope scope) {
        var candidate = locked(scope, true).filter(PaymentLink::valid)
                .filter(link -> !crypto.activeId().equals(link.keyId()));
        if (candidate.isEmpty()) return false;
        PaymentLink link = candidate.get();
        byte[] token = decrypt(link);
        try {
            byte[] envelope = crypto.encrypt(scope.collectorId(), scope.obligationId(), link.digest(), token);
            byte[] verified = crypto.decrypt(scope.collectorId(), scope.obligationId(), link.digest(),
                    crypto.activeId(), envelope);
            Arrays.fill(verified, (byte) 0);
            links.replaceEnvelope(scope, envelope, crypto.activeId());
            return true;
        } finally {
            Arrays.fill(token, (byte) 0);
        }
    }
}
