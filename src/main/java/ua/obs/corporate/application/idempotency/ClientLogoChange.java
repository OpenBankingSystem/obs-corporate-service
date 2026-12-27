package ua.obs.corporate.application.idempotency;

import ua.obs.corporate.domain.model.ClientLogo;

/** Fingerprint body of a logo change: the image is represented by its digest; logo is null for a removal. */
public record ClientLogoChange(long expectedRevision, ClientLogo logo) { }
