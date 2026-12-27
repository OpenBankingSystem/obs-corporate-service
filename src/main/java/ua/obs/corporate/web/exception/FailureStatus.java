package ua.obs.corporate.web.exception;

import ua.obs.corporate.application.exception.RequestFailure;

/** HTTP status of an application refusal. */
public final class FailureStatus {
    private FailureStatus() { }

    public static int of(RequestFailure failure) {
        return switch (failure.kind()) {
            case UNAUTHENTICATED -> 401;
            case DENIED -> 403;
            case INVALID -> 400;
            case UNAVAILABLE -> 503;
        };
    }
}
