package ua.obs.corporate.domain.exception;

public class RegistryProblem extends RuntimeException {
    public enum Reason {INVALID_REQUEST, NOT_FOUND, ALREADY_REGISTERED, STALE_REVISION, INVALID_TRANSITION, IDEMPOTENCY_CONFLICT, NOT_ACTIVE}

    private final Reason reason;

    public RegistryProblem(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
