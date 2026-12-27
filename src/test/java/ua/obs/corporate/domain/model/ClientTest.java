package ua.obs.corporate.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import ua.obs.corporate.domain.exception.RegistryProblem;

import static org.assertj.core.api.Assertions.*;

class ClientTest {
    private static final Instant CREATED = Instant.parse("2026-01-02T03:04:05Z");
    private static final Instant LATER = Instant.parse("2026-01-03T03:04:05Z");
    private static final ClientLogo LOGO = new ClientLogo("image/png", 100, "b".repeat(64));

    @Test
    void registrationStartsPendingWithoutLogo() {
        Client client = Client.register(details("ТОВ Приклад"), CREATED);
        assertThat(client.state()).isEqualTo(ClientState.PENDING);
        assertThat(client.revision()).isEqualTo(1);
        assertThat(client.createdAt()).isEqualTo(CREATED).isEqualTo(client.updatedAt());
        assertThat(client.closedAt()).isNull();
        assertThat(client.logo()).isNull();
    }

    @Test
    void onlyAnActiveCardCountsAsActive() {
        stored(ClientState.ACTIVE, null).requireActive();
        for (ClientState state : List.of(ClientState.PENDING, ClientState.SUSPENDED, ClientState.CLOSED))
            assertThat(problem(() -> stored(state, null).requireActive())).isEqualTo(RegistryProblem.Reason.NOT_ACTIVE);
    }

    @Test
    void revisionMustMatchAndBePositive() {
        Client client = stored(ClientState.ACTIVE, null);
        client.requireRevision(3);
        assertThat(problem(() -> client.requireRevision(2))).isEqualTo(RegistryProblem.Reason.STALE_REVISION);
        assertThat(problem(() -> client.requireRevision(0))).isEqualTo(RegistryProblem.Reason.INVALID_REQUEST);
    }

    @Test
    void detailsReplacementKeepsIdentityFieldsAndLogo() {
        Client client = stored(ClientState.SUSPENDED, LOGO);
        Client replaced = client.replaceDetails(details("Нова назва"), LATER);
        assertThat(replaced.details().legalName()).isEqualTo("Нова назва");
        assertThat(replaced.updatedAt()).isEqualTo(LATER);
        assertThat(replaced.logo()).isEqualTo(LOGO);
        ClientDetails otherIdentifier = new ClientDetails(ClientKind.LIMITED_LIABILITY, "ТОВ", null,
                new ClientIdentifier("UA", BusinessIdentifierScheme.EDRPOU, "00000002"), new ClientBankReference("bank", "1"),
                true, null, null, null, null, null, null, null, null, List.of());
        assertThat(problem(() -> client.replaceDetails(otherIdentifier, LATER))).isEqualTo(RegistryProblem.Reason.INVALID_TRANSITION);
    }

    @Test
    void closedCardIsFrozen() {
        Client closed = stored(ClientState.ACTIVE, LOGO).changeState(ClientState.CLOSED, LATER);
        assertThat(closed.closedAt()).isEqualTo(LATER);
        assertThat(problem(() -> closed.replaceDetails(details("Інша"), LATER))).isEqualTo(RegistryProblem.Reason.INVALID_TRANSITION);
        assertThat(problem(() -> closed.changeState(ClientState.ACTIVE, LATER))).isEqualTo(RegistryProblem.Reason.INVALID_TRANSITION);
        assertThat(problem(() -> closed.replaceLogo(LOGO, LATER))).isEqualTo(RegistryProblem.Reason.INVALID_TRANSITION);
        assertThat(problem(() -> closed.removeLogo(LATER))).isEqualTo(RegistryProblem.Reason.INVALID_TRANSITION);
    }

    @Test
    void repeatedStateAndMissingLogoRemovalAreNoOps() {
        Client client = stored(ClientState.ACTIVE, null);
        assertThat(client.changeState(ClientState.ACTIVE, LATER)).isSameAs(client);
        assertThat(client.removeLogo(LATER)).isSameAs(client);
        assertThat(problem(() -> client.changeState(ClientState.PENDING, LATER))).isEqualTo(RegistryProblem.Reason.INVALID_TRANSITION);
    }

    @Test
    void presentationChangesOnlyPhoneWebsiteAndDescription() {
        Client client = stored(ClientState.SUSPENDED, LOGO);
        ClientPresentation presentation = new ClientPresentation("https://example.test", "Виробник меблів");
        Client changed = client.replacePresentation("+380441234567", presentation, LATER);
        assertThat(changed.details().phone()).isEqualTo("+380441234567");
        assertThat(changed.details().withPhone(null)).isEqualTo(client.details());
        assertThat(changed.presentation()).isEqualTo(presentation);
        assertThat(changed.logo()).isEqualTo(LOGO);
        assertThat(changed.updatedAt()).isEqualTo(LATER);
        assertThat(changed.replacePresentation("+380441234567", presentation, LATER)).isSameAs(changed);
        assertThat(changed.replaceDetails(details("Нова назва"), LATER).presentation()).isEqualTo(presentation);
        Client closed = client.changeState(ClientState.CLOSED, LATER);
        assertThat(problem(() -> closed.replacePresentation(null, ClientPresentation.NONE, LATER))).isEqualTo(RegistryProblem.Reason.INVALID_TRANSITION);
        assertThat(problem(() -> client.replacePresentation("1".repeat(33), presentation, LATER))).isEqualTo(RegistryProblem.Reason.INVALID_REQUEST);
    }

    @Test
    void logoIsReplacedAndRemovedWithoutTouchingDetails() {
        Client client = stored(ClientState.PENDING, null);
        Client withLogo = client.replaceLogo(LOGO, LATER);
        assertThat(withLogo.logo()).isEqualTo(LOGO);
        assertThat(withLogo.details()).isEqualTo(client.details());
        assertThat(withLogo.removeLogo(LATER).logo()).isNull();
    }

    private static Client stored(ClientState state, ClientLogo logo) {
        return new Client(UUID.fromString("019d0100-0000-7000-8000-000000000001"), details("ТОВ Приклад"), state, 3,
                CREATED, CREATED, null, logo, ClientPresentation.NONE);
    }

    private static ClientDetails details(String legalName) {
        return new ClientDetails(ClientKind.LIMITED_LIABILITY, legalName, null,
                new ClientIdentifier("UA", BusinessIdentifierScheme.EDRPOU, "00000001"), new ClientBankReference("bank", "1"),
                true, null, null, null, null, null, null, null, null, List.of());
    }

    private static RegistryProblem.Reason problem(Runnable action) {
        try {
            action.run();
        } catch (RegistryProblem problem) {
            return problem.reason();
        }
        throw new AssertionError("RegistryProblem expected");
    }
}
