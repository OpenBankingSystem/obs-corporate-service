package ua.obs.corporate.domain.repository;

import java.util.Optional;
import java.util.UUID;

import ua.obs.corporate.domain.model.Client;

/** Loads complete aggregates for mutation under the calling transaction's lock. */
public interface ClientLocking {
    /**
     * Requires an active write transaction. Returns empty for an absent card; otherwise prevents concurrent mutations of
     * the returned card until the calling transaction completes. Acquiring the lock does not change the aggregate revision.
     */
    Optional<Client> findForUpdate(UUID id);
}
