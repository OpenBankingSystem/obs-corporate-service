package ua.obs.corporate.wire;

import java.util.UUID;

import org.springframework.stereotype.Component;
import ua.obs.corporate.api.v1.ChangeClientStateRequest;
import ua.obs.corporate.api.v1.ClientState;
import ua.obs.corporate.application.idempotency.ActivationFingerprints;

/** The activation step is fingerprinted as the ChangeClientStateRequest that onboarding receipts have always recorded. */
@Component
public class ProtobufActivationFingerprints implements ActivationFingerprints {
    @Override
    public byte[] of(UUID clientId, long expectedRevision, String key) {
        return ChangeClientStateRequest.newBuilder().setClientId(clientId.toString()).setExpectedRevision(expectedRevision)
                .setIdempotencyKey(key).setState(ClientState.CLIENT_STATE_ACTIVE).build().toByteArray();
    }
}
