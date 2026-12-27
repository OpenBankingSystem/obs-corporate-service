package ua.obs.corporate.application.port;

import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientDetails;

public interface ClientRegistration {
    Client register(String caller, String key, byte[] payload, ClientDetails details);
}
