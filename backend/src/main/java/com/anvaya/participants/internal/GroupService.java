package com.anvaya.participants.internal;

import com.anvaya.participants.api.GroupAccess;
import com.anvaya.participants.api.ParticipantAccess;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.List;
import java.util.HashSet;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class GroupService implements GroupAccess {
    private final GroupRepository groups;
    private final MembershipRepository memberships;
    private final ParticipantRepository participants;

    GroupService(GroupRepository groups, MembershipRepository memberships, ParticipantRepository participants) {
        this.groups = groups;
        this.memberships = memberships;
        this.participants = participants;
    }

    @Override
    @Transactional
    public Group create(long collector, String name) {
        return groups.save(new ParticipantGroup(collector, name, now())).dto(0);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(long collector, int page, int size) {
        var result = groups.findByCollectorIdOrderByIdAsc(collector, PageRequest.of(page, size));
        return new Page(result.map(group -> dto(collector, group)).getContent(),
                page, size, Long.toString(result.getTotalElements()));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Group> get(long collector, long group) {
        return groups.findByCollectorIdAndId(collector, group).map(value -> dto(collector, value));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<ParticipantAccess.Page> members(long collector, long group, int page, int size) {
        if (groups.findByCollectorIdAndId(collector, group).isEmpty()) return Optional.empty();
        var result = memberships.members(collector, group, PageRequest.of(page, size));
        return Optional.of(new ParticipantAccess.Page(result.map(Participant::profile).getContent(),
                page, size, Long.toString(result.getTotalElements())));
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Optional<Addition> add(long collector, long group, long participant) {
        var locked = groups.lockOwned(collector, group);
        if (locked.isEmpty() || participants.findByCollectorIdAndId(collector, participant).isEmpty())
            return Optional.empty();
        Instant now = now();
        boolean created = memberships.include(collector, group, participant, now) == 1;
        if (created) locked.orElseThrow().touch(now);
        var membership = memberships.findById(new GroupMembership.Key(collector, group, participant)).orElseThrow();
        return Optional.of(new Addition(membership.dto(), created));
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean remove(long collector, long group, long participant) {
        var locked = groups.lockOwned(collector, group);
        if (locked.isEmpty() || participants.findByCollectorIdAndId(collector, participant).isEmpty()) return false;
        if (memberships.remove(new GroupMembership.Key(collector, group, participant)) == 1)
            locked.orElseThrow().touch(now());
        return true;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockRoster(long collector, long group) {
        return groups.lockOwned(collector, group).isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> rosterIds(long collector, long group, int limit) {
        return memberships.rosterIds(collector, group, PageRequest.of(0, limit));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<SelectedMember> selectedMembers(long collector, long group, List<Long> ids, boolean lockParticipants) {
        if (ids.isEmpty()) return List.of();
        var selected = lockParticipants
                ? participants.lockSelected(collector, ids)
                : participants.findByCollectorIdAndIdInOrderByIdAsc(collector, ids);
        var current = new HashSet<>(memberships.selectedIds(collector, group, ids));
        return selected.stream().map(value -> new SelectedMember(value.id(), value.name(), current.contains(value.id()))).toList();
    }

    private Group dto(long collector, ParticipantGroup group) {
        return group.dto(memberships.countByIdCollectorIdAndIdGroupId(collector, group.id()));
    }

    private static Instant now() { return Instant.now().truncatedTo(ChronoUnit.MICROS); }
}
