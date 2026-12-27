package ua.obs.corporate.infrastructure.serialization;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import ua.obs.corporate.application.idempotency.ClientMutationFingerprint;
import ua.obs.corporate.application.idempotency.IdempotentRequests;

import static org.assertj.core.api.Assertions.assertThat;

class JacksonMutationFingerprintCodecTest {
    private static final UUID CLIENT = UUID.fromString("019d0100-0000-7000-8000-000000000001");

    @Test
    void preservesStoredFingerprintBytesForMutationBodiesAndNullBodies() {
        ObjectMapper json = JsonMapper.builder().build();
        IdempotentRequests requests = new IdempotentRequests(new JacksonMutationFingerprintCodec(json));
        MutationBody body = new MutationBody("ТОВ \"Клієнт\"", List.of("bank", "\n"), new byte[] {0, 1, -1});

        assertThat(requests.fingerprint(CLIENT, body))
                .isEqualTo(json.writeValueAsBytes(new ClientMutationFingerprint(CLIENT, body)));
        assertThat(requests.fingerprint(CLIENT, null))
                .isEqualTo(json.writeValueAsBytes(new ClientMutationFingerprint(CLIENT, null)));
    }

    @Test
    void retainsClientIdentityInTheStoredFingerprint() {
        ObjectMapper json = JsonMapper.builder().build();
        IdempotentRequests requests = new IdempotentRequests(new JacksonMutationFingerprintCodec(json));
        UUID otherClient = UUID.fromString("019d0100-0000-7000-8000-000000000002");

        byte[] first = requests.fingerprint(CLIENT, null);
        byte[] second = requests.fingerprint(otherClient, null);

        assertThat(first).isNotEqualTo(second);
        assertThat(json.readTree(first).get("clientId").asString()).isEqualTo(CLIENT.toString());
        assertThat(json.readTree(first).get("body").isNull()).isTrue();
    }

    private record MutationBody(String name, List<String> labels, byte[] logo) { }
}
