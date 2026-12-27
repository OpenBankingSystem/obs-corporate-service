package ua.obs.corporate.domain.repository;

import java.util.UUID;

import ua.obs.corporate.domain.model.Client;

/**
 * Writes client aggregates in the caller's active write transaction without committing it. Writes are flushed immediately,
 * so constraint or optimistic revision failures surface as a RegistryProblem before the call returns. Successful writes
 * remain subject to rollback together with other writes in that transaction.
 */
public interface ClientWriter {
    /** Stores a newly registered card with no identifier and initial revision one, returning the store-assigned identifier. */
    UUID add(Client client);

    /**
     * Persists the next state of an existing card obtained through {@link ClientLocking} in the same transaction. The
     * caller validates the expected revision before deriving that state; the store advances the revision when state changes.
     * The persisted revision is available through {@link ClientReader}, while the supplied immutable aggregate is unchanged.
     */
    void update(Client client);
}
