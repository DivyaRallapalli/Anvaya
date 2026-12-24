package com.anvaya.participants.internal;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface ParticipantRepository extends JpaRepository<Participant, Long> {
    Page<Participant> findByCollectorIdOrderByIdAsc(long collectorId, Pageable pageable);
    Optional<Participant> findByCollectorIdAndId(long collectorId, long id);

    List<Participant> findByCollectorIdAndIdInOrderByIdAsc(long collectorId, List<Long> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Participant p where p.collectorId = :collectorId and p.id in :ids order by p.id")
    List<Participant> lockSelected(long collectorId, List<Long> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Participant p where p.collectorId = :collectorId and p.id = :id")
    Optional<Participant> lockOwned(long collectorId, long id);
}
