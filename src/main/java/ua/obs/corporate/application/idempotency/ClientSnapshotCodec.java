package ua.obs.corporate.application.idempotency;

import ua.obs.corporate.domain.model.Client;

/**
 * Stored form of a mutation response; a replay must decode to exactly the snapshot that was encoded.
 * Implementations must continue decoding durable receipts written by earlier service versions.
 */
public interface ClientSnapshotCodec {
    byte[] encode(Client client);

    Client decode(byte[] encoded);
}
