package ua.obs.corporate.application.port;

import java.util.UUID;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientDetails;

public interface ClientOnboardingUseCases {
    Client activeClient(UUID clientId);
    Client registerActive(String caller, String commandId, byte[] registration, ClientDetails details);
}
