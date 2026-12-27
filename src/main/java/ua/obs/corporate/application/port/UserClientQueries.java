package ua.obs.corporate.application.port;

import java.util.UUID;
import ua.obs.corporate.domain.model.Client;

/** User-token query used by the gRPC channel. */
public interface UserClientQueries {
    Client forUser(String token, UUID clientId);
}
