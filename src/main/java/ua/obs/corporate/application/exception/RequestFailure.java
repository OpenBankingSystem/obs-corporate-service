package ua.obs.corporate.application.exception;

/**
 * Refusal outside the registry rules: authentication, authorization, request format or an unavailable dependency.
 * Each channel maps the kind to its own status; the code is the stable machine-readable reason.
 */
public final class RequestFailure extends RuntimeException {
    public enum Kind {UNAUTHENTICATED, DENIED, INVALID, UNAVAILABLE}

    private final Kind kind;
    private final String code;

    public RequestFailure(Kind kind, String code) {
        super(code);
        this.kind = kind;
        this.code = code;
    }

    public static RequestFailure unauthenticated(String code) {
        return new RequestFailure(Kind.UNAUTHENTICATED, code);
    }

    public static RequestFailure denied(String code) {
        return new RequestFailure(Kind.DENIED, code);
    }

    public static RequestFailure invalid(String code) {
        return new RequestFailure(Kind.INVALID, code);
    }

    public static RequestFailure unavailable(String code) {
        return new RequestFailure(Kind.UNAVAILABLE, code);
    }

    public Kind kind() {
        return kind;
    }

    public String code() {
        return code;
    }
}
