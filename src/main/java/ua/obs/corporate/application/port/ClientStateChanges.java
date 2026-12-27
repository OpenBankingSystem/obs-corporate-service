package ua.obs.corporate.application.port;

import java.util.UUID;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientState;

public interface ClientStateChanges {
    Client changeState(String caller, String key, byte[] payload, UUID id, long expected, ClientState state);
}
