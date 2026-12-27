package ua.obs.corporate.application.idempotency;

/** Immutable receipt: fingerprint is the request SHA-256 and response is the encoded original result. */
public record RecordedMutation(byte[] fingerprint, byte[] response) {
    public RecordedMutation {
        fingerprint = fingerprint.clone();
        response = response.clone();
    }

    @Override
    public byte[] fingerprint() {
        return fingerprint.clone();
    }

    @Override
    public byte[] response() {
        return response.clone();
    }
}
