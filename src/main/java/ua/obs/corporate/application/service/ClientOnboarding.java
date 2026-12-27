package ua.obs.corporate.application.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import ua.obs.corporate.application.idempotency.ActivationFingerprints;
import ua.obs.corporate.application.port.ClientLookup;
import ua.obs.corporate.application.port.ClientOnboardingUseCases;
import ua.obs.corporate.application.port.ClientRegistration;
import ua.obs.corporate.application.port.ClientStateChanges;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.domain.model.ClientDetails;
import ua.obs.corporate.domain.model.ClientState;

/**
 * Onboarding use cases. A company approved by onboarding is registered straight into ACTIVE, and people are attached
 * only to an active company. The caller is the verified onboarding workload.
 */
@Service
public class ClientOnboarding implements ClientOnboardingUseCases {
    private static final String ACTIVATION_SUFFIX = "-activate";

    private final ClientLookup clients;
    private final ClientRegistration registration;
    private final ClientStateChanges states;
    private final ActivationFingerprints activations;

    public ClientOnboarding(ClientLookup clients, ClientRegistration registration, ClientStateChanges states,
            ActivationFingerprints activations) {
        this.clients = clients;
        this.registration = registration;
        this.states = states;
        this.activations = activations;
    }

    @Override
    public Client activeClient(UUID clientId) {
        Client client = clients.read(clientId);
        client.requireActive();
        return client;
    }

    /**
     * Registration and activation are separate transactions with their own receipts, keyed commandId and
     * commandId-activate. A retry after a crash between the two commits replays the registration and finishes the
     * activation; a retry after both replays both and returns the original ACTIVE card.
     */
    @Override
    public Client registerActive(String caller, String commandId, byte[] registration, ClientDetails details) {
        Client registered = this.registration.register(caller, commandId, registration, details);
        String activationKey = commandId + ACTIVATION_SUFFIX;
        return states.changeState(caller, activationKey, activations.of(registered.id(), registered.revision(), activationKey),
                registered.id(), registered.revision(), ClientState.ACTIVE);
    }
}
