package com.anvaya.collections.internal;

import com.anvaya.collections.api.CollectionAccess;
import com.anvaya.participants.api.GroupAccess;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.HashSet;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static com.anvaya.collections.api.CollectionAccess.Reason.*;

@Service
class CollectionService implements CollectionAccess {
    private final CollectionRepository cycles;
    private final SelectionRepository selections;
    private final GroupAccess groups;

    CollectionService(CollectionRepository cycles, SelectionRepository selections, GroupAccess groups) {
        this.cycles = cycles;
        this.selections = selections;
        this.groups = groups;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Collection create(long owner, long group, Terms terms, List<Long> ids) {
        lockGroup(owner, group);
        var chosen = ids == null ? groups.rosterIds(owner, group, 501) : ids;
        validateSelection(owner, group, chosen);
        var now = now();
        var cycle = cycles.save(new CollectionCycle(owner, group, terms, now));
        for (long participant : chosen) selections.save(new CycleSelection(owner, cycle.id(), participant, now));
        return cycle.dto(chosen.size());
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Collection edit(long owner, long id, long version, Terms terms, List<Long> ids) {
        long group = cycles.groupId(owner, id).orElseThrow(() -> new Rejection(RESOURCE_NOT_FOUND));
        lockGroup(owner, group);
        var cycle = cycles.lockOwned(owner, id).orElseThrow(() -> new Rejection(RESOURCE_NOT_FOUND));
        requireDraft(cycle);
        if (cycle.version() != version) throw new Rejection(STALE_DRAFT_VERSION);
        validateSelection(owner, group, ids);
        var previous = new HashSet<>(selections.ids(owner, id));
        var chosen = new HashSet<>(ids);
        var now = now();
        for (long participant : previous) {
            if (!chosen.contains(participant)) selections.remove(new CycleSelection.Key(owner, id, participant));
        }
        for (long participant : ids) {
            if (!previous.contains(participant)) selections.save(new CycleSelection(owner, id, participant, now));
        }
        cycle.edit(terms, now);
        return cycle.dto(ids.size());
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Collection get(long owner, long id) {
        var cycle = owned(owner, id);
        if (cycle.activated()) throw new Rejection(RESOURCE_NOT_FOUND);
        return dto(owner, cycle);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(long owner, int page, int size, boolean activated) {
        if (activated) return new Page(List.of(), page, size, "0");
        var result = cycles.findByCollectorIdAndActivatedAtIsNullOrderByCreatedAtDescIdDesc(owner, PageRequest.of(page, size));
        return new Page(result.map(cycle -> dto(owner, cycle)).getContent(), page, size, Long.toString(result.getTotalElements()));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Preview preview(long owner, long id) {
        var cycle = owned(owner, id);
        requireDraft(cycle);
        var ids = selections.ids(owner, id);
        var members = groups.selectedMembers(owner, cycle.groupId(), ids, false).stream()
                .map(member -> new Participant(Long.toString(member.id()), member.name(), member.currentGroupMember())).toList();
        var issues = new java.util.ArrayList<Issue>();
        if (ids.isEmpty()) issues.add(new Issue("participantIds", "EMPTY_PARTICIPANT_SELECTION", "Select at least one participant."));
        if (members.stream().anyMatch(member -> !member.currentGroupMember()))
            issues.add(new Issue("participantIds", "ROSTER_CHANGED", "Remove participants who are no longer in the group."));
        var draft = cycle.dto(ids.size());
        return new Preview(draft.id(), draft.draftVersion(), draft.title(), draft.amountPaise(), draft.dueDate(),
                draft.currency(), members, ids.size(), draft.projectedExpectedPaise(), issues.isEmpty(), issues);
    }

    private void lockGroup(long owner, long group) {
        if (!groups.lockRoster(owner, group)) throw new Rejection(RESOURCE_NOT_FOUND);
    }

    private void validateSelection(long owner, long group, List<Long> ids) {
        if (ids.size() > 500 || new HashSet<>(ids).size() != ids.size())
            throw new Rejection(INVALID_PARTICIPANT_SELECTION);
        var members = groups.selectedMembers(owner, group, ids, true);
        if (members.size() != ids.size() || members.stream().anyMatch(member -> !member.currentGroupMember()))
            throw new Rejection(RESOURCE_NOT_FOUND);
    }

    private CollectionCycle owned(long owner, long id) {
        return cycles.findByCollectorIdAndId(owner, id).orElseThrow(() -> new Rejection(RESOURCE_NOT_FOUND));
    }
    private void requireDraft(CollectionCycle cycle) {
        if (cycle.activated()) throw new Rejection(COLLECTION_ACTIVATED);
    }
    private Collection dto(long owner, CollectionCycle cycle) {
        return cycle.dto(Math.toIntExact(selections.countByIdCollectorIdAndIdCycleId(owner, cycle.id())));
    }
    private static Instant now() { return Instant.now().truncatedTo(ChronoUnit.MICROS); }
}
