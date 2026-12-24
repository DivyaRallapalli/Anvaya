package com.anvaya.participants.internal;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface GroupRepository extends JpaRepository<ParticipantGroup, Long> {
    Page<ParticipantGroup> findByCollectorIdOrderByIdAsc(long collectorId, Pageable pageable);
    Optional<ParticipantGroup> findByCollectorIdAndId(long collectorId, long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from ParticipantGroup g where g.collectorId = :collectorId and g.id = :id")
    Optional<ParticipantGroup> lockOwned(long collectorId, long id);
}
