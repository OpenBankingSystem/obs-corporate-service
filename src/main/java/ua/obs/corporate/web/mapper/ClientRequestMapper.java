package ua.obs.corporate.web.mapper;

import java.io.IOException;
import java.io.InputStream;

import org.springframework.stereotype.Component;
import ua.obs.corporate.application.command.BrowseClients;
import ua.obs.corporate.application.command.ChangeClientState;
import ua.obs.corporate.application.command.ClientDetailsChange;
import ua.obs.corporate.application.command.RemoveClientLogo;
import ua.obs.corporate.application.command.ReplaceClientPresentation;
import ua.obs.corporate.application.command.ReplaceClientDetails;
import ua.obs.corporate.application.command.ReplaceClientLogo;
import ua.obs.corporate.domain.exception.RegistryProblem;
import ua.obs.corporate.domain.model.ClientAddress;
import ua.obs.corporate.domain.model.ClientEconomicActivity;
import ua.obs.corporate.domain.model.ClientKind;
import ua.obs.corporate.domain.model.ClientLogoImage;
import ua.obs.corporate.domain.model.ClientRegistration;
import ua.obs.corporate.domain.model.ClientState;
import ua.obs.corporate.domain.model.ClientTaxation;
import ua.obs.corporate.web.request.*;

import static ua.obs.corporate.domain.exception.RegistryProblem.Reason.INVALID_REQUEST;

/** Translates REST input into application commands; an unknown registry name is an INVALID_REQUEST. */
@Component
public final class ClientRequestMapper {

    /** An absent or empty filter matches every kind or state. */
    public BrowseClients browse(int pageSize, String pageToken, String kind, String state) {
        return new BrowseClients(pageSize, pageToken, isEmpty(kind) ? null : name(ClientKind.class, kind),
                isEmpty(state) ? null : name(ClientState.class, state));
    }

    public ReplaceClientDetails details(UpdateClientDetailsRequest request) {
        ClientDetailsRequest d = request.details();
        return new ReplaceClientDetails(request.expectedRevision(), new ClientDetailsChange(d.legalName(), d.shortName(), d.resident(),
                d.bankTypeCode(), d.email(), d.phone(), registration(d.registration()), taxation(d.taxation()),
                address(d.legalAddress()), address(d.postalAddress()), activity(d.primaryActivity()),
                d.additionalActivities().stream().map(this::activity).toList()));
    }

    public ChangeClientState state(UpdateClientStateRequest request) {
        return new ChangeClientState(request.expectedRevision(), name(ClientState.class, request.state()));
    }

    /** Reads at most one byte over the logo limit, so an oversized upload is never buffered in full. */
    public ReplaceClientLogo logo(long expectedRevision, String contentType, InputStream content) {
        try {
            return new ReplaceClientLogo(expectedRevision, contentType, content.readNBytes(ClientLogoImage.MAX_SIZE + 1));
        } catch (IOException ex) {
            throw new RegistryProblem(INVALID_REQUEST);
        }
    }

    public RemoveClientLogo logoRemoval(long expectedRevision) {
        return new RemoveClientLogo(expectedRevision);
    }

    /** Surrounding whitespace is dropped and a blank value means the field is cleared. */
    public ReplaceClientPresentation presentation(UpdatePresentationRequest request) {
        return new ReplaceClientPresentation(request.expectedRevision(), optional(request.phone()), optional(request.website()),
                optional(request.description()));
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private ClientRegistration registration(StateRegistrationRequest r) {
        return r == null ? null : new ClientRegistration(r.number(), r.date(), r.place());
    }

    private ClientTaxation taxation(TaxationRequest t) {
        return t == null ? null : new ClientTaxation(t.taxId(), t.registrationNumber(), t.registrationDate());
    }

    private ClientAddress address(AddressRequest a) {
        return a == null ? null : new ClientAddress(a.countryCode(), a.region(), a.city(), a.fullAddress(), a.postalCode(), a.street(), a.building());
    }

    private ClientEconomicActivity activity(EconomicActivityRequest a) {
        return a == null ? null : new ClientEconomicActivity(a.code(), a.name());
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }

    private static <E extends Enum<E>> E name(Class<E> type, String value) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new RegistryProblem(INVALID_REQUEST);
        }
    }
}
