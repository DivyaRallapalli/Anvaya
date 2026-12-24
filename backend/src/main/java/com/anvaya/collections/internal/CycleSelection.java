package com.anvaya.collections.internal;

import jakarta.persistence.*;
import java.io.Serializable;
import java.time.Instant;

@Entity
@Table(name = "cycle_selection")
class CycleSelection {
    @Embeddable
    record Key(long collectorId, long cycleId, long participantId) implements Serializable {}
    @EmbeddedId
    private Key id;
    @Column(updatable = false, nullable = false)
    private Instant selectedAt;
    protected CycleSelection() {}
    CycleSelection(long owner, long cycle, long participant, Instant now) {
        id = new Key(owner, cycle, participant);
        selectedAt = now;
    }
}
