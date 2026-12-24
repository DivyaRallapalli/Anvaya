package com.anvaya.participants.internal;

import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface MembershipRepository extends JpaRepository<GroupMembership, GroupMembership.Key> {
    long countByIdCollectorIdAndIdGroupId(long collector, long group);

    @Query("""
            select p from Participant p where p.collectorId = :collector and exists
            (select m from GroupMembership m where m.id.collectorId = :collector
             and m.id.groupId = :group and m.id.participantId = p.id)
            order by p.id
            """)
    Page<Participant> members(long collector, long group, Pageable pageable);

    @Query("select m.id.participantId from GroupMembership m where m.id.collectorId = :collector and m.id.groupId = :group order by m.id.participantId")
    List<Long> rosterIds(long collector, long group, Pageable pageable);

    @Query("select m.id.participantId from GroupMembership m where m.id.collectorId = :collector and m.id.groupId = :group and m.id.participantId in :ids")
    List<Long> selectedIds(long collector, long group, List<Long> ids);

    // Target only the membership primary key. A duplicate is a successful replay,
    // without aborting the transaction or suppressing unrelated constraint violations.
    @Modifying
    @Query(value = """
            insert into group_membership(collector_id, group_id, participant_id, joined_at)
            values (:collector, :group, :participant, :now)
            on conflict (collector_id, group_id, participant_id) do nothing
            """, nativeQuery = true)
    int include(long collector, long group, long participant, Instant now);

    @Modifying
    @Query("delete from GroupMembership m where m.id = :key")
    int remove(GroupMembership.Key key);
}
