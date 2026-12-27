package ua.obs.corporate.infrastructure.persistence.entity;

import java.io.Serializable;
import java.util.*;

import jakarta.persistence.*;

public class ClientActivityId implements Serializable {
    private UUID clientId;
    private String code;

    public ClientActivityId() {
    }

    public ClientActivityId(UUID clientId, String code) {
        this.clientId = clientId;
        this.code = code;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getCode() {
        return code;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ClientActivityId that && Objects.equals(clientId, that.clientId) && Objects.equals(code, that.code);
    }

    @Override
    public int hashCode() {
        return Objects.hash(clientId, code);
    }
}
