package ua.obs.corporate.wire;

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
import ua.obs.corporate.domain.exception.RegistryProblem;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Component;
import ua.obs.corporate.api.v1.*;
import ua.obs.corporate.application.pagination.ClientPage;

import static ua.obs.corporate.domain.exception.RegistryProblem.Reason.INVALID_REQUEST;

/** Translates the gRPC contract to the domain and back; every malformed wire value is an INVALID_REQUEST. */
@Component
public class ClientWireMapper {
    public UUID clientId(String value) {
        try {
            UUID id = UUID.fromString(required(value, 36));
            if (id.version() != 7 || id.variant() != 2 || !id.toString().equals(value)) throw invalid();
            return id;
        } catch (IllegalArgumentException ex) {
            throw invalid();
        }
    }

    /** Audit attribution for a client id that may itself be the reason of the refusal. */
    public String auditClientId(String value) {
        try {
            return clientId(value).toString();
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    public String idempotencyKey(String value) {
        return required(value, 128);
    }

    public ClientDetails registration(RegisterClientRequest request) {
        if (!request.hasDetails()) throw invalid();
        return details(request.getDetails());
    }

    public ClientDetails replacement(ReplaceClientDetailsRequest request) {
        if (!request.hasDetails()) throw invalid();
        return details(request.getDetails());
    }

    public ClientBankReference bankReference(LocateBankClientRequest request) {
        if (!request.hasBankReference()) throw invalid();
        return new ClientBankReference(required(request.getBankReference().getProviderCode(), 64),
                required(request.getBankReference().getBankClientId(), 100));
    }

    public ClientState state(ua.obs.corporate.api.v1.ClientState value) {
        try {
            return ClientState.valueOf(value.name().replace("CLIENT_STATE_", ""));
        } catch (IllegalArgumentException ex) {
            throw invalid();
        }
    }

    /** UNSPECIFIED means no filter. */
    public ClientState stateFilter(ua.obs.corporate.api.v1.ClientState value) {
        return value == ua.obs.corporate.api.v1.ClientState.CLIENT_STATE_UNSPECIFIED ? null : state(value);
    }

    /** UNSPECIFIED means no filter. */
    public ClientKind kindFilter(ua.obs.corporate.api.v1.ClientKind value) {
        if (value == ua.obs.corporate.api.v1.ClientKind.CLIENT_KIND_UNSPECIFIED) return null;
        try {
            return ClientKind.valueOf(value.name().replace("CLIENT_KIND_", ""));
        } catch (IllegalArgumentException ex) {
            throw invalid();
        }
    }

    public ClientDetails details(ua.obs.corporate.api.v1.ClientDetails wire) {
        if (!wire.hasIdentifier() || !wire.hasBankReference() || !wire.hasResident())
            throw invalid();
        try {
            BusinessIdentifier identifier = wire.getIdentifier();
            return new ClientDetails(ClientKind.valueOf(wire.getKind().name().replace("CLIENT_KIND_", "")),
                    text(wire.getLegalName()), text(wire.getShortName()),
                    new ClientIdentifier(upper(identifier.getCountryCode()),
                            BusinessIdentifierScheme.valueOf(identifier.getScheme().name().replace("IDENTIFIER_SCHEME_", "")), text(identifier.getValue())),
                    new ClientBankReference(text(wire.getBankReference().getProviderCode()), text(wire.getBankReference().getBankClientId())),
                    wire.getResident(), text(wire.getBankTypeCode()), text(wire.getEmail()), text(wire.getPhone()),
                    wire.hasRegistration() ? new ClientRegistration(text(wire.getRegistration().getNumber()),
                            wire.getRegistration().hasDate() ? date(wire.getRegistration().getDate()) : null, text(wire.getRegistration().getPlace())) : null,
                    wire.hasTaxation() ? new ClientTaxation(text(wire.getTaxation().getTaxId()), text(wire.getTaxation().getRegistrationNumber()),
                            wire.getTaxation().hasRegistrationDate() ? date(wire.getTaxation().getRegistrationDate()) : null) : null,
                    wire.hasLegalAddress() ? address(wire.getLegalAddress()) : null,
                    wire.hasPostalAddress() ? address(wire.getPostalAddress()) : null,
                    wire.hasPrimaryActivity() ? activity(wire.getPrimaryActivity()) : null,
                    wire.getAdditionalActivitiesList().stream().map(this::activity).toList());
        } catch (IllegalArgumentException | DateTimeException ex) {
            throw invalid();
        }
    }

    public CorporateClient client(Client client) {
        ClientDetails d = client.details();
        ua.obs.corporate.api.v1.ClientDetails.Builder details = ua.obs.corporate.api.v1.ClientDetails.newBuilder()
                .setKind(ua.obs.corporate.api.v1.ClientKind.valueOf("CLIENT_KIND_" + d.kind().name()))
                .setLegalName(d.legalName()).setResident(d.resident())
                .setIdentifier(BusinessIdentifier.newBuilder().setCountryCode(d.identifier().countryCode())
                        .setScheme(IdentifierScheme.valueOf("IDENTIFIER_SCHEME_" + d.identifier().scheme().name())).setValue(d.identifier().value()))
                .setBankReference(BankClientReference.newBuilder().setProviderCode(d.bankReference().providerCode()).setBankClientId(d.bankReference().bankClientId()));
        if (d.shortName() != null) details.setShortName(d.shortName());
        if (d.bankTypeCode() != null) details.setBankTypeCode(d.bankTypeCode());
        if (d.email() != null) details.setEmail(d.email());
        if (d.phone() != null) details.setPhone(d.phone());
        if (d.registration() != null) {
            StateRegistration.Builder registration = StateRegistration.newBuilder();
            if (d.registration().number() != null) registration.setNumber(d.registration().number());
            if (d.registration().date() != null) registration.setDate(date(d.registration().date()));
            if (d.registration().place() != null) registration.setPlace(d.registration().place());
            details.setRegistration(registration);
        }
        if (d.taxation() != null) {
            TaxRegistration.Builder taxation = TaxRegistration.newBuilder();
            if (d.taxation().taxId() != null) taxation.setTaxId(d.taxation().taxId());
            if (d.taxation().registrationNumber() != null)
                taxation.setRegistrationNumber(d.taxation().registrationNumber());
            if (d.taxation().registrationDate() != null)
                taxation.setRegistrationDate(date(d.taxation().registrationDate()));
            details.setTaxation(taxation);
        }
        if (d.legalAddress() != null) details.setLegalAddress(address(d.legalAddress()));
        if (d.postalAddress() != null) details.setPostalAddress(address(d.postalAddress()));
        if (d.primaryActivity() != null) details.setPrimaryActivity(activity(d.primaryActivity()));
        d.additionalActivities().forEach(a -> details.addAdditionalActivities(activity(a)));
        CorporateClient.Builder result = CorporateClient.newBuilder().setClientId(client.id().toString()).setDetails(details)
                .setState(ua.obs.corporate.api.v1.ClientState.valueOf("CLIENT_STATE_" + client.state().name())).setRevision(client.revision())
                .setCreatedAt(timestamp(client.createdAt())).setUpdatedAt(timestamp(client.updatedAt()));
        if (client.closedAt() != null) result.setClosedAt(timestamp(client.closedAt()));
        if (client.logo() != null) result.setLogo(ua.obs.corporate.api.v1.ClientLogo.newBuilder().setMediaType(client.logo().mediaType())
                .setSize(client.logo().size()).setDigest(client.logo().digest()));
        if (!client.presentation().equals(ClientPresentation.NONE)) {
            ua.obs.corporate.api.v1.ClientPresentation.Builder presentation = ua.obs.corporate.api.v1.ClientPresentation.newBuilder();
            if (client.presentation().website() != null) presentation.setWebsite(client.presentation().website());
            if (client.presentation().description() != null) presentation.setDescription(client.presentation().description());
            result.setPresentation(presentation);
        }
        return result.build();
    }

    /** Exact inverse of {@link #client(Client)}: unlike {@link #details}, stored values are not normalized. */
    public Client restore(CorporateClient wire) {
        ua.obs.corporate.api.v1.ClientDetails d = wire.getDetails();
        StateRegistration registration = d.getRegistration();
        TaxRegistration taxation = d.getTaxation();
        ClientDetails details = new ClientDetails(ClientKind.valueOf(d.getKind().name().replace("CLIENT_KIND_", "")),
                d.getLegalName(), d.hasShortName() ? d.getShortName() : null,
                new ClientIdentifier(d.getIdentifier().getCountryCode(),
                        BusinessIdentifierScheme.valueOf(d.getIdentifier().getScheme().name().replace("IDENTIFIER_SCHEME_", "")), d.getIdentifier().getValue()),
                new ClientBankReference(d.getBankReference().getProviderCode(), d.getBankReference().getBankClientId()),
                d.getResident(), d.hasBankTypeCode() ? d.getBankTypeCode() : null, d.hasEmail() ? d.getEmail() : null, d.hasPhone() ? d.getPhone() : null,
                d.hasRegistration() ? new ClientRegistration(registration.hasNumber() ? registration.getNumber() : null,
                        registration.hasDate() ? date(registration.getDate()) : null, registration.hasPlace() ? registration.getPlace() : null) : null,
                d.hasTaxation() ? new ClientTaxation(taxation.hasTaxId() ? taxation.getTaxId() : null,
                        taxation.hasRegistrationNumber() ? taxation.getRegistrationNumber() : null,
                        taxation.hasRegistrationDate() ? date(taxation.getRegistrationDate()) : null) : null,
                d.hasLegalAddress() ? storedAddress(d.getLegalAddress()) : null,
                d.hasPostalAddress() ? storedAddress(d.getPostalAddress()) : null,
                d.hasPrimaryActivity() ? storedActivity(d.getPrimaryActivity()) : null,
                d.getAdditionalActivitiesList().stream().map(this::storedActivity).toList());
        ClientLogo logo = wire.hasLogo() ? new ClientLogo(wire.getLogo().getMediaType(), wire.getLogo().getSize(), wire.getLogo().getDigest()) : null;
        ua.obs.corporate.api.v1.ClientPresentation p = wire.getPresentation();
        ClientPresentation presentation = new ClientPresentation(p.hasWebsite() ? p.getWebsite() : null, p.hasDescription() ? p.getDescription() : null);
        return new Client(UUID.fromString(wire.getClientId()), details,
                ClientState.valueOf(wire.getState().name().replace("CLIENT_STATE_", "")), wire.getRevision(),
                instant(wire.getCreatedAt()), instant(wire.getUpdatedAt()), wire.hasClosedAt() ? instant(wire.getClosedAt()) : null, logo,
                presentation);
    }

    public BrowseClientsResponse page(ClientPage page) {
        BrowseClientsResponse.Builder response = BrowseClientsResponse.newBuilder().setNextPageToken(page.nextPageToken());
        page.clients().forEach(client -> response.addClients(client(client)));
        return response.build();
    }

    private ClientAddress address(ua.obs.corporate.api.v1.ClientAddress a) {
        return new ClientAddress(upper(a.getCountryCode()), text(a.getRegion()), text(a.getCity()),
                text(a.getFullAddress()), text(a.getPostalCode()), text(a.getStreet()), text(a.getBuilding()));
    }

    private ua.obs.corporate.api.v1.ClientAddress address(ClientAddress a) {
        ua.obs.corporate.api.v1.ClientAddress.Builder b = ua.obs.corporate.api.v1.ClientAddress.newBuilder().setCountryCode(a.countryCode());
        if (a.region() != null) b.setRegion(a.region());
        if (a.city() != null) b.setCity(a.city());
        if (a.fullAddress() != null) b.setFullAddress(a.fullAddress());
        if (a.postalCode() != null) b.setPostalCode(a.postalCode());
        if (a.street() != null) b.setStreet(a.street());
        if (a.building() != null) b.setBuilding(a.building());
        return b.build();
    }

    private ClientEconomicActivity activity(EconomicActivity a) {
        return new ClientEconomicActivity(text(a.getCode()), text(a.getName()));
    }

    private ClientAddress storedAddress(ua.obs.corporate.api.v1.ClientAddress a) {
        return new ClientAddress(a.getCountryCode(), a.hasRegion() ? a.getRegion() : null, a.hasCity() ? a.getCity() : null,
                a.hasFullAddress() ? a.getFullAddress() : null, a.hasPostalCode() ? a.getPostalCode() : null,
                a.hasStreet() ? a.getStreet() : null, a.hasBuilding() ? a.getBuilding() : null);
    }

    private ClientEconomicActivity storedActivity(EconomicActivity a) {
        return new ClientEconomicActivity(a.getCode(), a.getName());
    }

    private EconomicActivity activity(ClientEconomicActivity a) {
        return EconomicActivity.newBuilder().setCode(a.code()).setName(a.name()).build();
    }

    private LocalDate date(CivilDate d) {
        if (d.getYear() < 1 || d.getYear() > 9999) throw invalid();
        return LocalDate.of(d.getYear(), d.getMonth(), d.getDay());
    }

    private CivilDate date(LocalDate d) {
        return CivilDate.newBuilder().setYear(d.getYear()).setMonth(d.getMonthValue()).setDay(d.getDayOfMonth()).build();
    }

    private com.google.protobuf.Timestamp timestamp(Instant i) {
        return com.google.protobuf.Timestamp.newBuilder().setSeconds(i.getEpochSecond()).setNanos(i.getNano()).build();
    }

    private Instant instant(com.google.protobuf.Timestamp t) {
        return Instant.ofEpochSecond(t.getSeconds(), t.getNanos());
    }

    private String required(String s, int maximum) {
        if (s.isBlank() || s.length() > maximum || s.indexOf('\0') >= 0 || !s.equals(s.strip())) throw invalid();
        return s;
    }

    private String text(String s) {
        if (s.indexOf('\0') >= 0) throw invalid();
        String trimmed = s.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String upper(String s) {
        String value = text(s);
        return value == null ? null : value.toUpperCase(Locale.ROOT);
    }

    private static RegistryProblem invalid() {
        return new RegistryProblem(INVALID_REQUEST);
    }
}
