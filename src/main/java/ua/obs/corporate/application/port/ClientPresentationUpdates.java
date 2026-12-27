package ua.obs.corporate.application.port;

import java.util.UUID;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientPresentation;

public interface ClientPresentationUpdates {
    Client replacePresentation(String caller, String key, byte[] payload, UUID id, long expected, String phone,
            ClientPresentation presentation);
}
