package ua.obs.corporate.application.idempotency;

import java.util.function.Supplier;
import ua.obs.corporate.application.journal.ClientChange;
import ua.obs.corporate.domain.model.Client;

/**
 * Executes or replays one mutation inside the caller's transaction. An identical caller/change/key/payload replays
 * the original snapshot without executing the action; changed payloads fail with IDEMPOTENCY_CONFLICT.
 * The receipt and action must commit or roll back together, and failed actions must not leave a completed receipt.
 */
public interface ClientMutations {
    Client execute(String caller, ClientChange change, String key, byte[] payload, Supplier<Client> action);
}
