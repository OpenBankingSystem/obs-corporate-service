package ua.obs.corporate.application.port;

import java.util.UUID;
import ua.obs.corporate.domain.model.ClientLogoImage;

/** Required logo read; absence is reported as NOT_FOUND. */
public interface ClientLogoQueries {
    ClientLogoImage logo(UUID id);
}
