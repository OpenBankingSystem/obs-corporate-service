package ua.obs.corporate.application.access;

import java.util.UUID;

/** Obtains a fresh decision that the identity belongs to the requested company. */
public interface ClientMembership {
    void requireMembership(AccessIdentity identity, UUID clientId);
}
