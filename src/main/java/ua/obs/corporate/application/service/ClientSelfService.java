package ua.obs.corporate.application.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.access.AccessAuthentication;
import ua.obs.corporate.application.access.ClientMembership;
import ua.obs.corporate.application.access.PermissionAccess;
import ua.obs.corporate.application.journal.AuditedClientMutation;
import ua.obs.corporate.application.journal.ClientChange;
import ua.obs.corporate.application.port.ClientLookup;
import ua.obs.corporate.application.port.ClientLogoUpdates;
import ua.obs.corporate.application.port.ClientPresentationUpdates;
import ua.obs.corporate.application.port.ClientSelfServiceUseCases;
import ua.obs.corporate.application.access.ClientPermission;
import ua.obs.corporate.application.access.PermissionGrant;
import ua.obs.corporate.application.command.RemoveClientLogo;
import ua.obs.corporate.application.command.ReplaceClientLogo;
import ua.obs.corporate.application.command.ReplaceClientPresentation;
import ua.obs.corporate.application.exception.RequestFailure;
import ua.obs.corporate.application.idempotency.ClientLogoChange;
import ua.obs.corporate.application.idempotency.IdempotentRequests;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientLogoImage;
import ua.obs.corporate.domain.model.ClientPresentation;

/**
 * Edits made by the company's own users to its non-critical presentation. Every call checks the live membership,
 * DETAILS_READ and the permission of each field it changes; the access service decides, nothing is cached.
 */
@Service
public class ClientSelfService implements ClientSelfServiceUseCases {
    private final ClientLookup clients;
    private final ClientLogoUpdates logos;
    private final ClientPresentationUpdates presentations;
    private final ClientMembership membership;
    private final PermissionAccess access;
    private final IdempotentRequests requests;

    public ClientSelfService(ClientLookup clients, ClientLogoUpdates logos, ClientPresentationUpdates presentations,
            ClientMembership membership, PermissionAccess access, IdempotentRequests requests) {
        this.clients = clients;
        this.logos = logos;
        this.presentations = presentations;
        this.membership = membership;
        this.access = access;
        this.requests = requests;
    }

    /** The user's permission table over Corporate's whole catalogue, in catalogue order. */
    @Override
    public List<PermissionGrant> permissions(AccessIdentity identity) {
        UUID clientId = selectedClient(identity);
        membership.requireMembership(identity, clientId);
        List<PermissionGrant> table = new ArrayList<>();
        for (ClientPermission permission : ClientPermission.values())
            table.add(new PermissionGrant(permission, access.allows(identity, clientId, permission)));
        return table;
    }

    /**
     * Only fields that differ from the stored card need their permission, so a form may resend values the user cannot
     * edit. The comparison is with the current card; when it is not at the expected revision the registry refuses the
     * change as STALE_REVISION, and a retry with the same key replays the original response.
     */
    @AuditedClientMutation(ClientChange.REPLACE_PRESENTATION)
    @Override
    public Client replacePresentation(AccessIdentity identity, String key, ReplaceClientPresentation command) {
        UUID clientId = authorize(identity);
        String requestKey = requests.key(key);
        ClientPresentation presentation = new ClientPresentation(command.website(), command.description());
        Client current = clients.read(clientId);
        if (!Objects.equals(current.details().phone(), command.phone())) access.require(identity, clientId, ClientPermission.PHONE_UPDATE);
        if (!Objects.equals(current.presentation().website(), command.website()))
            access.require(identity, clientId, ClientPermission.WEBSITE_UPDATE);
        if (!Objects.equals(current.presentation().description(), command.description()))
            access.require(identity, clientId, ClientPermission.DESCRIPTION_UPDATE);
        return presentations.replacePresentation(identity.auditCaller(), requestKey, requests.fingerprint(clientId, command), clientId,
                command.expectedRevision(), command.phone(), presentation);
    }

    @AuditedClientMutation(ClientChange.REPLACE_LOGO)
    @Override
    public Client replaceLogo(AccessIdentity identity, String key, ReplaceClientLogo command) {
        UUID clientId = authorize(identity);
        access.require(identity, clientId, ClientPermission.LOGO_UPDATE);
        String requestKey = requests.key(key);
        ClientLogoImage image = ClientLogoImage.of(command.mediaType(), command.content());
        byte[] payload = requests.fingerprint(clientId, new ClientLogoChange(command.expectedRevision(), image.metadata()));
        return logos.replaceLogo(identity.auditCaller(), requestKey, payload, clientId, command.expectedRevision(), image);
    }

    @AuditedClientMutation(ClientChange.REMOVE_LOGO)
    @Override
    public Client removeLogo(AccessIdentity identity, String key, RemoveClientLogo command) {
        UUID clientId = authorize(identity);
        access.require(identity, clientId, ClientPermission.LOGO_UPDATE);
        byte[] payload = requests.fingerprint(clientId, new ClientLogoChange(command.expectedRevision(), null));
        return logos.removeLogo(identity.auditCaller(), requests.key(key), payload, clientId, command.expectedRevision());
    }

    private UUID authorize(AccessIdentity identity) {
        UUID clientId = selectedClient(identity);
        membership.requireMembership(identity, clientId);
        access.require(identity, clientId, ClientPermission.DETAILS_READ);
        return clientId;
    }

    private UUID selectedClient(AccessIdentity identity) {
        if (identity.realm() != AccessAuthentication.Realm.CLIENT || identity.clientId() == null)
            throw RequestFailure.denied("ACCESS_DENIED");
        return identity.clientId();
    }
}
