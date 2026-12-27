package ua.obs.corporate.infrastructure.persistence.entity;

import jakarta.persistence.*;

import java.time.*;
import java.util.*;

import org.hibernate.annotations.JdbcTypeCode;
import ua.obs.corporate.domain.model.ClientAddress;

import static org.hibernate.type.SqlTypes.CHAR;

@Entity
@Table(name = "client_addresses", schema = "corporate")
@IdClass(ClientAddressId.class)
public class ClientAddressEntity {
    @Id
    @Column(name = "client_id", nullable = false)
    private UUID clientId;
    @Id
    @Column(name = "address_type", length = 8, nullable = false)
    private String addressType;
    @JdbcTypeCode(CHAR)
    @Column(name = "country_code", length = 2)
    private String countryCode;
    @Column(name = "region", length = 100)
    private String region;
    @Column(name = "city", length = 100)
    private String city;
    @Column(name = "full_address", length = 1000)
    private String fullAddress;
    @Column(name = "postal_code", length = 20)
    private String postalCode;
    @Column(name = "street", length = 255)
    private String street;
    @Column(name = "building", length = 50)
    private String building;

    protected ClientAddressEntity() {
    }

    public ClientAddressEntity(UUID clientId, String type, ClientAddress value) {
        this.clientId = clientId;
        addressType = type;
        countryCode = value.countryCode();
        region = value.region();
        city = value.city();
        fullAddress = value.fullAddress();
        postalCode = value.postalCode();
        street = value.street();
        building = value.building();
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getAddressType() {
        return addressType;
    }

    public ClientAddress value() {
        return new ClientAddress(countryCode, region, city, fullAddress, postalCode, street, building);
    }
}
