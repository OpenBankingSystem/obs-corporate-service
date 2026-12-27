package ua.obs.corporate.application.port;

import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.command.*;
import ua.obs.corporate.application.pagination.ClientPage;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientLogoImage;

/** Bank channel entry point, after administrator authentication. */
public interface BankClientUseCases {
    ClientPage browse(AccessIdentity identity, BrowseClients query);
    Client read(AccessIdentity identity, String clientRef);
    ClientLogoImage logo(AccessIdentity identity, String clientRef);
    Client replaceDetails(AccessIdentity identity, String clientRef, String key, ReplaceClientDetails command);
    Client changeState(AccessIdentity identity, String clientRef, String key, ChangeClientState command);
    Client replaceLogo(AccessIdentity identity, String clientRef, String key, ReplaceClientLogo command);
    Client removeLogo(AccessIdentity identity, String clientRef, String key, RemoveClientLogo command);
}
