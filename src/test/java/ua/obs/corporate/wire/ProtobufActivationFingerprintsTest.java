package ua.obs.corporate.wire;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import ua.obs.corporate.api.v1.ChangeClientStateRequest;
import ua.obs.corporate.api.v1.ClientState;

import static org.assertj.core.api.Assertions.assertThat;

class ProtobufActivationFingerprintsTest {
    @Test
    void matchesTheBytesThatEarlierReleasesRecordedInReceipts() {
        UUID id = UUID.fromString("019d0100-0000-7000-8000-000000000001");
        // Built exactly as the onboarding handler did before the use case moved to the application layer.
        byte[] legacy = ChangeClientStateRequest.newBuilder().setClientId(id.toString()).setExpectedRevision(1)
                .setIdempotencyKey("command-1-activate").setState(ClientState.CLIENT_STATE_ACTIVE).build().toByteArray();
        assertThat(new ProtobufActivationFingerprints().of(id, 1, "command-1-activate")).isEqualTo(legacy);
    }
}
