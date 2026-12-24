package com.anvaya.collections.internal;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;

interface CollectionRepository extends JpaRepository<CollectionCycle, Long> {
    Optional<CollectionCycle> findByCollectorIdAndId(long owner, long id);
    @Query("select c.groupId from CollectionCycle c where c.collectorId = :owner and c.id = :id")
    Optional<Long> groupId(long owner, long id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CollectionCycle c where c.collectorId = :owner and c.id = :id")
    Optional<CollectionCycle> lockOwned(long owner, long id);
    Page<CollectionCycle> findByCollectorIdAndActivatedAtIsNullOrderByCreatedAtDescIdDesc(long owner, Pageable pageable);
}
