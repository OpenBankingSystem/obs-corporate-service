package ua.obs.corporate.domain.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientBankReference;
import ua.obs.corporate.domain.model.ClientKind;
import ua.obs.corporate.domain.model.ClientState;

/**
 * Reads complete client aggregates, including relation values and logo metadata, without loading image bytes or changing
 * state. The caller supplies the transaction when several reads must share a consistent snapshot. Reads within a write
 * transaction observe that transaction's successful aggregate writes, including the store-assigned identifier and revision.
 */
public interface ClientReader {
    /** Returns empty when no aggregate has the given identifier. */
    Optional<Client> find(UUID id);

    /** Returns empty when no aggregate has the given bank reference. */
    Optional<Client> findByBankReference(ClientBankReference reference);

    /**
     * Returns at most {@code limit} cards in ascending creation-time and identifier order. Null kind and state filters
     * match every value. A position has both {@code afterCreated} and {@code afterId} set, or both null for the first page;
     * positioned results start strictly after that pair. The caller supplies a positive limit.
     */
    List<Client> page(ClientKind kind, ClientState state, Instant afterCreated, UUID afterId, int limit);
}
