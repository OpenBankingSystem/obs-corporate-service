package ua.obs.corporate.application.port;

import ua.obs.corporate.application.pagination.ClientPage;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientBankReference;
import ua.obs.corporate.domain.model.ClientKind;
import ua.obs.corporate.domain.model.ClientState;

/** Registry browsing and reads for channels that need the complete query catalogue. */
public interface ClientRegistryQueries extends ClientLookup, ClientLogoQueries {
    Client locate(ClientBankReference reference);
    ClientPage browse(String caller, int size, String token, ClientKind kind, ClientState state);
}
