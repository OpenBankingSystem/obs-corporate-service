package ua.obs.corporate.web.mapper;

import java.util.List;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import ua.obs.corporate.application.access.ClientPermission;
import ua.obs.corporate.application.access.PermissionGrant;
import ua.obs.corporate.application.pagination.ClientPage;
import ua.obs.corporate.application.reference.ClientReferences;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientAddress;
import ua.obs.corporate.domain.model.ClientDetails;
import ua.obs.corporate.domain.model.ClientEconomicActivity;
import ua.obs.corporate.domain.model.ClientIdentifier;
import ua.obs.corporate.domain.model.ClientLogo;
import ua.obs.corporate.domain.model.ClientLogoImage;
import ua.obs.corporate.domain.model.ClientPresentation;
import ua.obs.corporate.domain.model.ClientRegistration;
import ua.obs.corporate.domain.model.ClientTaxation;
import ua.obs.corporate.web.response.*;

/** REST views of the Client aggregate. Public channel views never contain internal UUIDs or bank references. */
@Component
public final class ClientViewMapper {

    private final ClientReferences references;

    public ClientViewMapper(ClientReferences references) {
        this.references = references;
    }

    public ClientSummaryResponse summary(Client client) {
        ClientDetails details = client.details();
        return new ClientSummaryResponse(details.kind().name(), details.legalName(), details.shortName(), client.state().name(),
                details.resident(), client.presentation().description(), logo(client.logo()));
    }

    public ClientContactsResponse contacts(Client client) {
        ClientDetails details = client.details();
        return new ClientContactsResponse(details.email(), details.phone(), client.presentation().website(),
                address(details.legalAddress()), address(details.postalAddress()));
    }

    public ClientRegistrationResponse registration(Client client) {
        ClientDetails details = client.details();
        return new ClientRegistrationResponse(identifier(details.identifier()), registration(details.registration()), taxation(details.taxation()));
    }

    public ClientActivitiesResponse activities(Client client) {
        ClientDetails details = client.details();
        return new ClientActivitiesResponse(activity(details.primaryActivity()), activities(details.additionalActivities()));
    }

    public WebClientResponse web(Client client) {
        return new WebClientResponse(summary(client), contacts(client), registration(client), activities(client));
    }

    public MobileClientResponse mobile(Client client) {
        return new MobileClientResponse(summary(client), contacts(client), registration(client), activities(client));
    }

    public BankClientResponse bank(Client client) {
        return new BankClientResponse(references.encode(client.id()), bankDetails(client.details()), client.state().name(),
                client.revision(), client.createdAt(), client.updatedAt(), logo(client.logo()), presentation(client.presentation()));
    }

    public CompanyPresentationResponse presentation(Client client) {
        return new CompanyPresentationResponse(client.details().phone(), client.presentation().website(),
                client.presentation().description(), logo(client.logo()), client.revision());
    }

    public PermissionsResponse permissions(List<PermissionGrant> grants) {
        return new PermissionsResponse(ClientPermission.CATALOGUE_VERSION, grants.stream().map(grant -> new PermissionResponse(
                grant.permission().featureCode(), grant.permission().action(), grant.permission().title(),
                grant.permission().description(), grant.granted())).toList());
    }

    public BankClientsResponse bankPage(ClientPage page) {
        return new BankClientsResponse(page.clients().stream().map(this::bank).toList(), page.nextPageToken());
    }

    /** The content type is fixed so the image is served regardless of the Accept header. */
    public ResponseEntity<byte[]> image(ClientLogoImage image) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.mediaType()))
                .eTag(image.metadata().digest()).body(image.content());
    }

    private BankClientDetailsResponse bankDetails(ClientDetails d) {
        return new BankClientDetailsResponse(d.kind().name(), d.legalName(), d.shortName(), identifier(d.identifier()),
                new BankReferenceResponse(d.bankReference().providerCode(), d.bankReference().bankClientId()), d.resident(),
                d.bankTypeCode(), d.email(), d.phone(), registration(d.registration()), taxation(d.taxation()),
                address(d.legalAddress()), address(d.postalAddress()), activity(d.primaryActivity()), activities(d.additionalActivities()));
    }

    private IdentifierResponse identifier(ClientIdentifier identifier) {
        return new IdentifierResponse(identifier.countryCode(), identifier.scheme().name(), identifier.value());
    }

    private StateRegistrationResponse registration(ClientRegistration registration) {
        return registration == null ? null : new StateRegistrationResponse(registration.number(), registration.date(), registration.place());
    }

    private TaxationResponse taxation(ClientTaxation taxation) {
        return taxation == null ? null : new TaxationResponse(taxation.taxId(), taxation.registrationNumber(), taxation.registrationDate());
    }

    private AddressResponse address(ClientAddress a) {
        return a == null ? null : new AddressResponse(a.countryCode(), a.region(), a.city(), a.fullAddress(), a.postalCode(), a.street(), a.building());
    }

    private EconomicActivityResponse activity(ClientEconomicActivity activity) {
        return activity == null ? null : new EconomicActivityResponse(activity.code(), activity.name());
    }

    private List<EconomicActivityResponse> activities(List<ClientEconomicActivity> activities) {
        return activities.stream().map(this::activity).toList();
    }

    private PresentationResponse presentation(ClientPresentation presentation) {
        return new PresentationResponse(presentation.website(), presentation.description());
    }

    private LogoResponse logo(ClientLogo logo) {
        return logo == null ? null : new LogoResponse(logo.mediaType(), logo.size(), logo.digest());
    }
}
