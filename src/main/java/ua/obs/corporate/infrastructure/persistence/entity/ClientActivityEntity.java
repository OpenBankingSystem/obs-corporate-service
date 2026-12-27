package ua.obs.corporate.infrastructure.persistence.entity;

import jakarta.persistence.*;

import java.time.*;
import java.util.*;

import ua.obs.corporate.domain.model.ClientEconomicActivity;

@Entity
@Table(name = "client_activities", schema = "corporate")
@IdClass(ClientActivityId.class)
public class ClientActivityEntity {
    @Id
    @Column(name = "client_id", nullable = false)
    private UUID clientId;
    @Id
    @Column(length = 25, nullable = false)
    private String code;
    @Column(length = 255, nullable = false)
    private String name;
    @Column(name = "is_primary", nullable = false)
    private boolean primaryActivity;

    protected ClientActivityEntity() {
    }

    public ClientActivityEntity(UUID clientId, ClientEconomicActivity value, boolean primary) {
        this.clientId = clientId;
        code = value.code();
        name = value.name();
        primaryActivity = primary;
    }

    public UUID getClientId() {
        return clientId;
    }

    public boolean isPrimaryActivity() {
        return primaryActivity;
    }

    public ClientEconomicActivity value() {
        return new ClientEconomicActivity(code, name);
    }
}
