package ua.obs.corporate.application.port;

import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientLogoImage;

public interface CurrentClientQueries {
    Client current(AccessIdentity identity);
    ClientLogoImage currentLogo(AccessIdentity identity);
}
