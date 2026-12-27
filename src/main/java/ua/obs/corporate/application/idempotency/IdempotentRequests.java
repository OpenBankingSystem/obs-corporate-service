package ua.obs.corporate.application.idempotency;

import java.util.UUID;

import org.springframework.stereotype.Component;
import ua.obs.corporate.application.exception.RequestFailure;

/** Idempotency key and request fingerprint of REST mutations, shared by the bank and the company channels. */
@Component
public final class IdempotentRequests {
    private final MutationFingerprintCodec fingerprints;

    public IdempotentRequests(MutationFingerprintCodec fingerprints) {
        this.fingerprints = fingerprints;
    }

    public String key(String value) {
        if (value.isBlank() || value.length() > 128 || !value.equals(value.strip()) || value.chars().anyMatch(Character::isISOControl))
            throw RequestFailure.invalid("INVALID_IDEMPOTENCY_KEY");
        return value;
    }

    public byte[] fingerprint(UUID clientId, Object body) {
        return fingerprints.encode(new ClientMutationFingerprint(clientId, body));
    }
}
