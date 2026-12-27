package ua.obs.corporate.application.port;

import java.util.UUID;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientLogoImage;

public interface ClientLogoUpdates {
    Client replaceLogo(String caller, String key, byte[] payload, UUID id, long expected, ClientLogoImage image);
    Client removeLogo(String caller, String key, byte[] payload, UUID id, long expected);
}
