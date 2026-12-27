package ua.obs.corporate.infrastructure.serialization;

import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import ua.obs.corporate.application.idempotency.ClientMutationFingerprint;
import ua.obs.corporate.application.idempotency.MutationFingerprintCodec;

/** Preserves the JSON envelope stored by REST idempotency receipts. */
@Component
public final class JacksonMutationFingerprintCodec implements MutationFingerprintCodec {
    private final ObjectMapper json;

    public JacksonMutationFingerprintCodec(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public byte[] encode(ClientMutationFingerprint fingerprint) {
        return json.writeValueAsBytes(fingerprint);
    }
}
