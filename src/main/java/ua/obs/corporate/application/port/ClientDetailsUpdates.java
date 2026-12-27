package ua.obs.corporate.application.port;

import java.util.UUID;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientDetails;

public interface ClientDetailsUpdates {
    Client replace(String caller, String key, byte[] payload, UUID id, long expected, ClientDetails details);
}
