package com.anvaya.participants.internal;

import com.anvaya.participants.api.GroupAccess;
import jakarta.persistence.*;
import java.io.Serializable;
import java.time.Instant;

@Entity
@Table(name = "group_membership")
class GroupMembership {
    @Embeddable
    record Key(long collectorId, long groupId, long participantId) implements Serializable {}

    @EmbeddedId
    private Key id;
    @Column(updatable = false, nullable = false)
    private Instant joinedAt;

    protected GroupMembership() {}

    GroupAccess.Membership dto() {
        return new GroupAccess.Membership(Long.toString(id.groupId()), Long.toString(id.participantId()), joinedAt);
    }
}
