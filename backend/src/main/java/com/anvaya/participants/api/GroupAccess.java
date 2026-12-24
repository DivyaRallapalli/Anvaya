package com.anvaya.participants.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface GroupAccess {
    record Group(String id, String name, String memberCount, Instant createdAt, Instant updatedAt) {}
    record Page(List<Group> items, int page, int size, String totalItems) {}
    record Membership(String groupId, String participantId, Instant joinedAt) {}
    record Addition(Membership membership, boolean created) {}

    record SelectedMember(long id, String name, boolean currentGroupMember) {}
    // Internal collection use cases join the caller's transaction.
    boolean lockRoster(long collector, long group);
    List<Long> rosterIds(long collector, long group, int limit);
    List<SelectedMember> selectedMembers(long collector, long group, List<Long> ids, boolean lockParticipants);

    Group create(long collector, String name);
    Page list(long collector, int page, int size);
    Optional<Group> get(long collector, long group);
    Optional<ParticipantAccess.Page> members(long collector, long group, int page, int size);
    Optional<Addition> add(long collector, long group, long participant);
    boolean remove(long collector, long group, long participant);
}
