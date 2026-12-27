package ua.obs.corporate.application.idempotency;

import java.time.Instant;
import java.util.Optional;

/** Durable responses of completed mutations, keyed by caller, operation and the caller's idempotency key. */
public interface MutationReceipts {
    /** Serializes retries of one request across replicas until the current transaction ends. */
    void lock(String caller, String operation, String key);

    /** Reads a completed request after acquiring its lock; absence means the action may be attempted. */
    Optional<RecordedMutation> find(String caller, String operation, String key);

    /** Stores the original snapshot under the acquired lock, in the same transaction as the action. */
    void record(String caller, String operation, String key, byte[] fingerprint, byte[] response, Instant at);
}
