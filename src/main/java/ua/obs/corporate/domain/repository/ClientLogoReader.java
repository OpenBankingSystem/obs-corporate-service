package ua.obs.corporate.domain.repository;

import java.util.Optional;
import java.util.UUID;

import ua.obs.corporate.domain.model.ClientLogoImage;

/** Reads image bytes separately from the client aggregate, using the caller's transaction for snapshot consistency. */
public interface ClientLogoReader {
    /**
     * Returns empty when the aggregate is absent, its logo metadata is absent, or image bytes are absent. An available
     * image uses the media type recorded by the aggregate; stored bytes alone never expose a logo.
     */
    Optional<ClientLogoImage> findLogo(UUID id);
}
