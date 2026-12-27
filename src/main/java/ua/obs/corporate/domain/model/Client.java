package ua.obs.corporate.domain.model;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import ua.obs.corporate.domain.exception.RegistryProblem;

import static ua.obs.corporate.domain.exception.RegistryProblem.Reason.INVALID_REQUEST;
import static ua.obs.corporate.domain.exception.RegistryProblem.Reason.INVALID_TRANSITION;
import static ua.obs.corporate.domain.exception.RegistryProblem.Reason.NOT_ACTIVE;
import static ua.obs.corporate.domain.exception.RegistryProblem.Reason.STALE_REVISION;

/**
 * Aggregate root of the registry. Kind, business identifier and bank reference are fixed at registration and a
 * closed card is frozen. Every change returns the next state; the repository persists it and advances the revision.
 * Presentation is never null; registry detail replacements leave it and the logo untouched.
 */
public record Client(UUID id, ClientDetails details, ClientState state, long revision,
                     Instant createdAt, Instant updatedAt, Instant closedAt, ClientLogo logo,
                     ClientPresentation presentation) {

    public Client {
        Objects.requireNonNull(presentation, "presentation");
    }

    /**
     * A new card starts PENDING; the identifier is assigned when the card is stored.
     */
    public static Client register(ClientDetails details, Instant at) {
        return new Client(null, details, ClientState.PENDING, 1, at, at, null, null, ClientPresentation.NONE);
    }

    /**
     * For operations that attach something, such as people or products, to a working company.
     */
    public void requireActive() {
        if (state != ClientState.ACTIVE) throw new RegistryProblem(NOT_ACTIVE);
    }

    public void requireRevision(long expected) {
        if (expected < 1) throw new RegistryProblem(INVALID_REQUEST);
        if (revision != expected) throw new RegistryProblem(STALE_REVISION);
    }

    public Client replaceDetails(ClientDetails replacement, Instant at) {
        requireOpen();
        if (details.kind() != replacement.kind() || !details.identifier().equals(replacement.identifier())
                || !details.bankReference().equals(replacement.bankReference()))
            throw new RegistryProblem(INVALID_TRANSITION);
        return new Client(id, replacement, state, revision, createdAt, at, closedAt, logo, presentation);
    }

    /**
     * Returns this card unchanged when it is already in the requested state.
     */
    public Client changeState(ClientState next, Instant at) {
        if (!state.permits(next)) throw new RegistryProblem(INVALID_TRANSITION);
        if (state == next) return this;
        return new Client(id, details, next, revision, createdAt, at, next == ClientState.CLOSED ? at : null, logo, presentation);
    }

    public Client replaceLogo(ClientLogo replacement, Instant at) {
        requireOpen();
        return new Client(id, details, state, revision, createdAt, at, closedAt, replacement, presentation);
    }

    /**
     * Returns this card unchanged when it has no logo.
     */
    public Client removeLogo(Instant at) {
        requireOpen();
        if (logo == null) return this;
        return new Client(id, details, state, revision, createdAt, at, closedAt, null, presentation);
    }

    /**
     * Self-service edit by the company's own users. Returns this card unchanged when nothing differs.
     */
    public Client replacePresentation(String phone, ClientPresentation replacement, Instant at) {
        requireOpen();
        if (Objects.equals(details.phone(), phone) && presentation.equals(replacement)) return this;
        return new Client(id, details.withPhone(phone), state, revision, createdAt, at, closedAt, logo, replacement);
    }

    private void requireOpen() {
        if (state == ClientState.CLOSED) throw new RegistryProblem(INVALID_TRANSITION);
    }
}
