package com.anvaya.identity.internal;

import jakarta.persistence.*;
import java.time.Instant;
import com.anvaya.identity.api.CollectorPrincipal;

@Entity
@Table(name = "collector")
class Collector {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, updatable = false)
    private String email;
    @Column(name = "display_name", nullable = false)
    private String displayName;
    @Column(name = "password_hash", nullable = false)
    private String passwordHash;
    @Column(name = "created_at", insertable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", insertable = false, updatable = false)
    private Instant updatedAt;

    protected Collector() {}

    Collector(String email, String displayName, String passwordHash) {
        this.email = email;
        this.displayName = displayName;
        this.passwordHash = passwordHash;
    }

    String passwordHash() { return passwordHash; }
    CollectorPrincipal principal() { return new CollectorPrincipal(id, displayName, email); }
}
