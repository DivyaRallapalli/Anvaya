package com.anvaya.participants.internal;

import com.anvaya.participants.api.ParticipantAccess;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "participant")
class Participant {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "collector_id", nullable = false, updatable = false)
    private long collectorId;
    private String name;
    private String contactEmail;
    private String contactPhone;
    @Column(updatable = false, nullable = false)
    private Instant createdAt;
    private Instant updatedAt;

    protected Participant() {}

    Participant(long collectorId, ParticipantAccess.Input input, Instant now) {
        this.collectorId = collectorId;
        this.createdAt = now;
        replace(input, now);
    }

    void replace(ParticipantAccess.Input input, Instant now) {
        name = input.name();
        contactEmail = input.contactEmail();
        contactPhone = input.contactPhone();
        updatedAt = now;
    }

    long id() { return id; }
    String name() { return name; }

    ParticipantAccess.Profile profile() {
        return new ParticipantAccess.Profile(id.toString(), name, contactEmail, contactPhone, createdAt, updatedAt);
    }
}
