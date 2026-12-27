package ua.obs.corporate.infrastructure.persistence.entity;

import jakarta.persistence.*;

import java.time.*;
import java.util.*;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import ua.obs.corporate.domain.model.BusinessIdentifierScheme;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientAddress;
import ua.obs.corporate.domain.model.ClientBankReference;
import ua.obs.corporate.domain.model.ClientDetails;
import ua.obs.corporate.domain.model.ClientEconomicActivity;
import ua.obs.corporate.domain.model.ClientIdentifier;
import ua.obs.corporate.domain.model.ClientKind;
import ua.obs.corporate.domain.model.ClientLogo;
import ua.obs.corporate.domain.model.ClientPresentation;
import ua.obs.corporate.domain.model.ClientRegistration;
import ua.obs.corporate.domain.model.ClientState;
import ua.obs.corporate.domain.model.ClientTaxation;

import static org.hibernate.type.SqlTypes.CHAR;

/** Row of the Client aggregate; the rules live in the domain model, this class only maps its state. */
@Entity
@Table(name = "clients", schema = "corporate")
public class ClientEntity {
    @Id
    @Generated
    @ColumnDefault("uuidv7()")
    @Column(name = "client_id")
    private UUID id;
    @Version
    @Column(nullable = false)
    private long revision = 1;
    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 32)
    private ClientKind kind;
    @Column(name = "legal_name", nullable = false, length = 255)
    private String legalName;
    @Column(name = "short_name", nullable = true, length = 255)
    private String shortName;
    @JdbcTypeCode(CHAR)
    @Column(name = "country_code", nullable = false, length = 2)
    private String countryCode;
    @Enumerated(EnumType.STRING)
    @Column(name = "identifier_scheme", nullable = false, length = 32)
    private BusinessIdentifierScheme identifierScheme;
    @Column(name = "identifier_value", nullable = false, length = 100)
    private String identifierValue;
    @Column(name = "provider_code", nullable = false, length = 64)
    private String providerCode;
    @Column(name = "bank_client_id", nullable = false, length = 100)
    private String bankClientId;
    @Column(name = "resident", nullable = false)
    private boolean resident;
    @Column(name = "bank_type_code", nullable = true, length = 32)
    private String bankTypeCode;
    @Column(name = "email", nullable = true, length = 255)
    private String email;
    @Column(name = "phone", nullable = true, length = 32)
    private String phone;
    @Column(name = "registration_number", nullable = true, length = 255)
    private String registrationNumber;
    @Column(name = "registration_date", nullable = true)
    private LocalDate registrationDate;
    @Column(name = "registration_place", nullable = true, length = 255)
    private String registrationPlace;
    @Column(name = "tax_id", nullable = true, length = 20)
    private String taxId;
    @Column(name = "tax_registration_number", nullable = true, length = 100)
    private String taxRegistrationNumber;
    @Column(name = "tax_registration_date", nullable = true)
    private LocalDate taxRegistrationDate;
    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private ClientState state;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    @Column(name = "closed_at", nullable = true)
    private Instant closedAt;
    @Column(name = "logo_media_type", nullable = true, length = 32)
    private String logoMediaType;
    @Column(name = "logo_size", nullable = true)
    private Integer logoSize;
    @JdbcTypeCode(CHAR)
    @Column(name = "logo_sha256", nullable = true, length = 64)
    private String logoDigest;
    @Column(name = "website", nullable = true, length = 255)
    private String website;
    @Column(name = "description", nullable = true, length = 2000)
    private String description;

    protected ClientEntity() {
    }

    public ClientEntity(Client client) {
        ClientDetails details = client.details();
        kind = details.kind();
        countryCode = details.identifier().countryCode();
        identifierScheme = details.identifier().scheme();
        identifierValue = details.identifier().value();
        providerCode = details.bankReference().providerCode();
        bankClientId = details.bankReference().bankClientId();
        createdAt = client.createdAt();
        apply(client);
    }

    /** Copies the next aggregate state. Identity fields are fixed at registration and JPA manages the revision. */
    public void apply(Client client) {
        ClientDetails d = client.details();
        legalName = d.legalName();
        shortName = d.shortName();
        resident = d.resident();
        bankTypeCode = d.bankTypeCode();
        email = d.email();
        phone = d.phone();
        registrationNumber = d.registration() == null ? null : d.registration().number();
        registrationDate = d.registration() == null ? null : d.registration().date();
        registrationPlace = d.registration() == null ? null : d.registration().place();
        taxId = d.taxation() == null ? null : d.taxation().taxId();
        taxRegistrationNumber = d.taxation() == null ? null : d.taxation().registrationNumber();
        taxRegistrationDate = d.taxation() == null ? null : d.taxation().registrationDate();
        state = client.state();
        updatedAt = client.updatedAt();
        closedAt = client.closedAt();
        ClientLogo logo = client.logo();
        logoMediaType = logo == null ? null : logo.mediaType();
        logoSize = logo == null ? null : logo.size();
        logoDigest = logo == null ? null : logo.digest();
        website = client.presentation().website();
        description = client.presentation().description();
    }

    public Client toDomain(ClientAddress legal, ClientAddress postal, ClientEconomicActivity primary, List<ClientEconomicActivity> additional) {
        ClientRegistration registration = registrationNumber == null && registrationDate == null && registrationPlace == null ? null :
                new ClientRegistration(registrationNumber, registrationDate, registrationPlace);
        ClientTaxation taxation = taxId == null && taxRegistrationNumber == null && taxRegistrationDate == null ? null :
                new ClientTaxation(taxId, taxRegistrationNumber, taxRegistrationDate);
        ClientDetails details = new ClientDetails(kind, legalName, shortName,
                new ClientIdentifier(countryCode, identifierScheme, identifierValue), new ClientBankReference(providerCode, bankClientId),
                resident, bankTypeCode, email, phone, registration, taxation, legal, postal, primary, additional);
        ClientLogo logo = logoMediaType == null ? null : new ClientLogo(logoMediaType, logoSize, logoDigest);
        return new Client(id, details, state, revision, createdAt, updatedAt, closedAt, logo, new ClientPresentation(website, description));
    }

    public UUID getId() {
        return id;
    }

    public String getLogoMediaType() {
        return logoMediaType;
    }
}
