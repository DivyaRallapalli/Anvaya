package com.anvaya.participants.internal;

import com.anvaya.participants.api.GroupAccess;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "participant_group")
class ParticipantGroup {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(updatable = false, nullable = false)
    private long collectorId;
    @Column(updatable = false, nullable = false)
    private String name;
    @Column(updatable = false, nullable = false)
    private Instant createdAt;
    private Instant updatedAt;

    protected ParticipantGroup() {}

    ParticipantGroup(long collectorId, String name, Instant now) {
        this.collectorId = collectorId;
        this.name = name;
        createdAt = updatedAt = now;
    }

    long id() { return id; }
    void touch(Instant now) { updatedAt = now; }

    GroupAccess.Group dto(long count) {
        return new GroupAccess.Group(id.toString(), name, Long.toString(count), createdAt, updatedAt);
    }
}
