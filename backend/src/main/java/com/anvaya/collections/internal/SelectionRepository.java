package com.anvaya.collections.internal;

import java.util.List;
import org.springframework.data.jpa.repository.*;

interface SelectionRepository extends JpaRepository<CycleSelection, CycleSelection.Key> {
    @Query("select s.id.participantId from CycleSelection s where s.id.collectorId = :owner and s.id.cycleId = :cycle order by s.id.participantId")
    List<Long> ids(long owner, long cycle);
    long countByIdCollectorIdAndIdCycleId(long owner, long cycle);
    @Modifying
    @Query("delete from CycleSelection s where s.id = :key")
    void remove(CycleSelection.Key key);
}
