package com.anvaya.collections.internal;

import com.anvaya.collections.api.CollectionAccess;
import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.math.BigInteger;

@Entity
@Table(name = "collection_cycle")
class CollectionCycle {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(updatable = false, nullable = false)
    private long collectorId;
    @Column(updatable = false, nullable = false)
    private long groupId;
    private String title;
    private long amountPaise;
    private LocalDate dueDate;
    private long draftVersion;
    private Instant activatedAt;
    @Column(updatable = false, nullable = false)
    private Instant createdAt;
    private Instant updatedAt;

    protected CollectionCycle() {}
    CollectionCycle(long owner, long group, CollectionAccess.Terms terms, Instant now) {
        collectorId = owner;
        groupId = group;
        createdAt = now;
        replace(terms, now);
    }
    long id() { return id; }
    long groupId() { return groupId; }
    long version() { return draftVersion; }
    boolean activated() { return activatedAt != null; }
    void activate(Instant now) {
        if (activated()) throw new IllegalStateException("Collection already activated");
        activatedAt = now;
        updatedAt = now;
    }
    CollectionAccess.ActivationResult activationResult(int count, boolean replayed) {
        if (!activated() || count < 1 || count > 500) throw new IllegalStateException("Invalid issued collection");
        return new CollectionAccess.ActivationResult(id.toString(), "ACTIVATED", Long.toString(draftVersion),
                count, activatedAt, replayed);
    }
    void edit(CollectionAccess.Terms terms, Instant now) {
        draftVersion = Math.incrementExact(draftVersion);
        replace(terms, now);
    }
    private void replace(CollectionAccess.Terms terms, Instant now) {
        title = terms.title();
        amountPaise = terms.amountPaise();
        dueDate = terms.dueDate();
        updatedAt = now;
    }
    CollectionAccess.Collection dto(int count) {
        return dto(count, null);
    }
    CollectionAccess.Collection dto(int count, com.anvaya.obligations.api.ObligationReads.Totals totals) {
        return new CollectionAccess.Collection(id.toString(), Long.toString(groupId), title,
                Long.toString(amountPaise), dueDate, "INR", activated() ? "ACTIVATED" : "DRAFT", Long.toString(draftVersion),
                createdAt, updatedAt, activatedAt, count, activated() ? null : BigInteger.valueOf(amountPaise).multiply(BigInteger.valueOf(count)).toString(), totals);
    }
}
