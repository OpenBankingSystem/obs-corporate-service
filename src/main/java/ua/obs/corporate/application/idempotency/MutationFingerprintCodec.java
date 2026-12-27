package ua.obs.corporate.application.idempotency;

/** Produces the stable mutation representation used by existing idempotency receipts. */
public interface MutationFingerprintCodec {
    byte[] encode(ClientMutationFingerprint fingerprint);
}
