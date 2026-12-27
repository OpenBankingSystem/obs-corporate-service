package ua.obs.corporate.infrastructure.persistence.entity;

import java.io.Serializable;
import java.util.*;

import jakarta.persistence.*;

public class ClientAddressId implements Serializable {
    private UUID clientId;
    private String addressType;

    public ClientAddressId() {
    }

    public ClientAddressId(UUID clientId, String addressType) {
        this.clientId = clientId;
        this.addressType = addressType;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getAddressType() {
        return addressType;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ClientAddressId that && Objects.equals(clientId, that.clientId) && Objects.equals(addressType, that.addressType);
    }

    @Override
    public int hashCode() {
        return Objects.hash(clientId, addressType);
    }
}
