package ua.obs.corporate.application.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.access.AccessAuthentication;
import ua.obs.corporate.application.access.ClientMembership;
import ua.obs.corporate.application.access.PermissionAccess;
import ua.obs.corporate.application.port.ClientLookup;
import ua.obs.corporate.application.port.ClientLogoQueries;
import ua.obs.corporate.application.port.CurrentClientQueries;
import ua.obs.corporate.application.port.UserClientQueries;
import ua.obs.corporate.application.access.ClientPermission;
import ua.obs.corporate.application.exception.RequestFailure;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientLogoImage;

/** Reads on behalf of a client user: Auth, then active membership, then profile permission, then the registry. */
@Service
public final class ClientCorporateQueries implements CurrentClientQueries, UserClientQueries {
    private final ClientLookup clients;
    private final ClientLogoQueries logos;
    private final AccessAuthentication authentication;
    private final ClientMembership membership;
    private final PermissionAccess access;

    public ClientCorporateQueries(ClientLookup clients, ClientLogoQueries logos, AccessAuthentication authentication,
            ClientMembership membership, PermissionAccess access) {
        this.clients = clients;
        this.logos = logos;
        this.authentication = authentication;
        this.membership = membership;
        this.access = access;
    }

    @Override
    public Client current(AccessIdentity identity) {
        UUID clientId = selectedClient(identity);
        authorize(identity, clientId);
        return clients.read(clientId);
    }

    @Override
    public ClientLogoImage currentLogo(AccessIdentity identity) {
        UUID clientId = selectedClient(identity);
        authorize(identity, clientId);
        return logos.logo(clientId);
    }

    @Override
    public Client forUser(String token, UUID clientId) {
        AccessIdentity identity = authentication.authenticate(AccessAuthentication.Realm.CLIENT, token);
        authorize(identity, clientId);
        return clients.read(clientId);
    }

    private UUID selectedClient(AccessIdentity identity) {
        if (identity.realm() != AccessAuthentication.Realm.CLIENT || identity.clientId() == null)
            throw RequestFailure.denied("ACCESS_DENIED");
        return identity.clientId();
    }

    private void authorize(AccessIdentity identity, UUID clientId) {
        membership.requireMembership(identity, clientId);
        access.require(identity, clientId, ClientPermission.DETAILS_READ);
    }
}
