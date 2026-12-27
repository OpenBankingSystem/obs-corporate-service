package ua.obs.corporate.application.service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import ua.obs.corporate.application.idempotency.ActivationFingerprints;
import ua.obs.corporate.application.port.ClientLookup;
import ua.obs.corporate.application.port.ClientRegistration;
import ua.obs.corporate.application.port.ClientStateChanges;
import ua.obs.corporate.domain.exception.RegistryProblem;
import ua.obs.corporate.domain.model.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClientOnboardingTest {
    static final String CALLER = "spiffe://obs.test/onboarding";
    static final UUID ID = UUID.fromString("019d0100-0000-7000-8000-000000000001");
    static final ClientDetails DETAILS = new ClientDetails(ClientKind.LIMITED_LIABILITY, "ТОВ Приклад", null,
            new ClientIdentifier("UA", BusinessIdentifierScheme.EDRPOU, "00000001"), new ClientBankReference("bank", "1"),
            true, null, null, null, null, null, null, null, null, List.of());
    final ClientLookup clients = mock(ClientLookup.class);
    final ClientRegistration registration = mock(ClientRegistration.class);
    final ClientStateChanges states = mock(ClientStateChanges.class);
    final ActivationFingerprints fingerprints = (id, revision, key) -> (id + "|" + revision + "|" + key).getBytes(StandardCharsets.UTF_8);
    final ClientOnboarding onboarding = new ClientOnboarding(clients, registration, states, fingerprints);

    @Test
    void registersThenActivatesWithSeparateStableReceipts() {
        Client pending = client(ClientState.PENDING, 1);
        Client active = client(ClientState.ACTIVE, 2);
        byte[] registration = {1, 2, 3};
        when(this.registration.register(CALLER, "command-1", registration, DETAILS)).thenReturn(pending);
        when(states.changeState(eq(CALLER), eq("command-1-activate"), any(), eq(ID), eq(1L), eq(ClientState.ACTIVE))).thenReturn(active);

        assertThat(onboarding.registerActive(CALLER, "command-1", registration, DETAILS)).isEqualTo(active);
        assertThat(onboarding.registerActive(CALLER, "command-1", registration, DETAILS)).isEqualTo(active);

        ArgumentCaptor<byte[]> payloads = ArgumentCaptor.forClass(byte[].class);
        verify(states, times(2)).changeState(eq(CALLER), eq("command-1-activate"), payloads.capture(), eq(ID), eq(1L), eq(ClientState.ACTIVE));
        assertThat(payloads.getAllValues()).allSatisfy(payload ->
                assertThat(payload).isEqualTo(fingerprints.of(ID, 1, "command-1-activate")));
    }

    @Test
    void onlyAnActiveCompanyPassesValidation() {
        when(clients.read(ID)).thenReturn(client(ClientState.ACTIVE, 2));
        assertThat(onboarding.activeClient(ID).state()).isEqualTo(ClientState.ACTIVE);
        for (ClientState state : List.of(ClientState.PENDING, ClientState.SUSPENDED, ClientState.CLOSED)) {
            when(clients.read(ID)).thenReturn(client(state, 2));
            assertThatThrownBy(() -> onboarding.activeClient(ID)).isInstanceOfSatisfying(RegistryProblem.class,
                    problem -> assertThat(problem.reason()).isEqualTo(RegistryProblem.Reason.NOT_ACTIVE));
        }
    }

    private static Client client(ClientState state, long revision) {
        Instant at = Instant.parse("2026-01-02T03:04:05Z");
        return new Client(ID, DETAILS, state, revision, at, at, state == ClientState.CLOSED ? at : null, null, ClientPresentation.NONE);
    }
}
