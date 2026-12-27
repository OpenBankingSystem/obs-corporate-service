package ua.obs.corporate.application.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.access.BankPermission;
import ua.obs.corporate.application.access.AccessAuthentication;
import ua.obs.corporate.application.access.PermissionAccess;
import ua.obs.corporate.application.journal.AuditedClientMutation;
import ua.obs.corporate.application.journal.ClientChange;
import ua.obs.corporate.application.port.BankClientUseCases;
import ua.obs.corporate.application.port.ClientRegistryQueries;
import ua.obs.corporate.application.port.ManagedClientChanges;
import ua.obs.corporate.application.command.BrowseClients;
import ua.obs.corporate.application.command.ChangeClientState;
import ua.obs.corporate.application.command.RemoveClientLogo;
import ua.obs.corporate.application.command.ReplaceClientDetails;
import ua.obs.corporate.application.command.ReplaceClientLogo;
import ua.obs.corporate.application.exception.RequestFailure;
import ua.obs.corporate.application.idempotency.ClientLogoChange;
import ua.obs.corporate.application.idempotency.IdempotentRequests;
import ua.obs.corporate.application.pagination.ClientPage;
import ua.obs.corporate.application.reference.ClientReferences;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientDetails;
import ua.obs.corporate.domain.model.ClientLogoImage;

/**
 * Bank manager use cases. The administrator entitlement is enforced before these methods run; each call also checks
 * the operation permission for the decoded client, and the audit caller comes from the verified bank identity.
 */
@Service
public class BankClientManagement implements BankClientUseCases {
    private final ClientRegistryQueries queries;
    private final ManagedClientChanges changes;
    private final PermissionAccess access;
    private final ClientReferences references;
    private final IdempotentRequests requests;

    public BankClientManagement(ClientRegistryQueries queries, ManagedClientChanges changes, PermissionAccess access,
            ClientReferences references, IdempotentRequests requests) {
        this.queries = queries;
        this.changes = changes;
        this.access = access;
        this.references = references;
        this.requests = requests;
    }

    @Override
    public ClientPage browse(AccessIdentity identity, BrowseClients query) {
        requireBank(identity);
        // Global list is deliberately a separate permission. No post-filtering of an unrestricted page.
        access.require(identity, null, BankPermission.LIST_ALL);
        return queries.browse(identity.auditCaller(), query.pageSize(), query.pageToken(), query.kind(), query.state());
    }

    @Override
    public Client read(AccessIdentity identity, String clientRef) {
        return queries.read(authorize(identity, clientRef, BankPermission.CLIENT_READ));
    }

    @Override
    public ClientLogoImage logo(AccessIdentity identity, String clientRef) {
        return queries.logo(authorize(identity, clientRef, BankPermission.CLIENT_READ));
    }

    @AuditedClientMutation(ClientChange.REPLACE_DETAILS)
    @Override
    public Client replaceDetails(AccessIdentity identity, String clientRef, String key, ReplaceClientDetails command) {
        UUID id = authorize(identity, clientRef, BankPermission.DETAILS_UPDATE);
        String requestKey = requests.key(key);
        // Identity fields are taken from Corporate, never from the submitted request.
        ClientDetails original = queries.read(id).details();
        return changes.replace(identity.auditCaller(), requestKey, requests.fingerprint(id, command), id, command.expectedRevision(),
                command.details().applyTo(original));
    }

    @AuditedClientMutation(ClientChange.CHANGE_STATE)
    @Override
    public Client changeState(AccessIdentity identity, String clientRef, String key, ChangeClientState command) {
        UUID id = authorize(identity, clientRef, BankPermission.STATE_CHANGE);
        return changes.changeState(identity.auditCaller(), requests.key(key), requests.fingerprint(id, command), id,
                command.expectedRevision(), command.state());
    }

    @AuditedClientMutation(ClientChange.REPLACE_LOGO)
    @Override
    public Client replaceLogo(AccessIdentity identity, String clientRef, String key, ReplaceClientLogo command) {
        UUID id = authorize(identity, clientRef, BankPermission.DETAILS_UPDATE);
        String requestKey = requests.key(key);
        ClientLogoImage image = ClientLogoImage.of(command.mediaType(), command.content());
        byte[] payload = requests.fingerprint(id, new ClientLogoChange(command.expectedRevision(), image.metadata()));
        return changes.replaceLogo(identity.auditCaller(), requestKey, payload, id, command.expectedRevision(), image);
    }

    @AuditedClientMutation(ClientChange.REMOVE_LOGO)
    @Override
    public Client removeLogo(AccessIdentity identity, String clientRef, String key, RemoveClientLogo command) {
        UUID id = authorize(identity, clientRef, BankPermission.DETAILS_UPDATE);
        byte[] payload = requests.fingerprint(id, new ClientLogoChange(command.expectedRevision(), null));
        return changes.removeLogo(identity.auditCaller(), requests.key(key), payload, id, command.expectedRevision());
    }

    private UUID authorize(AccessIdentity identity, String clientRef, BankPermission permission) {
        requireBank(identity);
        UUID id = references.decode(clientRef);
        access.require(identity, id, permission);
        return id;
    }

    private void requireBank(AccessIdentity identity) {
        if (identity.realm() != AccessAuthentication.Realm.BANK) throw RequestFailure.denied("ACCESS_DENIED");
    }
}
