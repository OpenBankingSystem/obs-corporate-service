package ua.obs.corporate.infrastructure.persistence.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;

@Entity
@Table(name = "registry_audit", schema = "corporate")
public class RegistryAuditEntity {
    @Id
    @Generated
    @ColumnDefault("uuidv7()")
    @Column(name = "event_id")
    private UUID id;
    @Column(name = "client_id", nullable = false)
    private UUID clientId;
    @Column(length = 512, nullable = false)
    private String caller;
    @Column(length = 64, nullable = false)
    private String action;
    @Column(nullable = false)
    private long revision;
    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    protected RegistryAuditEntity() {
    }

    public RegistryAuditEntity(UUID clientId, String caller, String action, long revision, Instant occurredAt) {
        this.clientId = clientId;
        this.caller = caller;
        this.action = action;
        this.revision = revision;
        this.occurredAt = occurredAt;
    }
}
