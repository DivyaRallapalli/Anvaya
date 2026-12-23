package com.anvaya.identity.internal;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

interface CollectorRepository extends JpaRepository<Collector, Long> {
    Optional<Collector> findByEmail(String email);

    @Transactional
    @Modifying
    @Query(value = "update collector set password_hash = :replacement, updated_at = clock_timestamp() where id = :id and password_hash = :original", nativeQuery = true)
    int upgradeHash(long id, String original, String replacement);
}
