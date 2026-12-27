package ua.obs.corporate.audit;

import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.access.AccessAuthentication.Realm;
import ua.obs.corporate.application.exception.RequestFailure;
import ua.obs.corporate.domain.exception.RegistryProblem;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.HeuristicCompletionException;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Request-local verified attribution and failure deduplication across nested adapters. */
public final class CorporateAuditScope implements AutoCloseable {
    public static final String FAILURE_RECORDED = CorporateAuditScope.class.getName() + ".failureRecorded";
    private static final ThreadLocal<CorporateAuditScope> CURRENT = new ThreadLocal<>();
    private final CorporateAuditScope previous;
    private final AuditContext context;
    private boolean failureRecorded;
    private boolean committedOutcome;
    private CorporateAuditScope(AuditContext context) {
        this.context = context; previous = CURRENT.get(); CURRENT.set(this);
    }
    public static CorporateAuditScope open(AuditContext context) { return new CorporateAuditScope(context); }
    public static AuditContext context(String caller) {
        return CURRENT.get() == null ? AuditContext.trustedCaller(caller) : CURRENT.get().context;
    }
    public static AuditContext identity(AccessIdentity identity) {
        return identity.realm() == Realm.BANK
                ? AuditContext.employee(identity.userId(), identity.sessionId())
                : AuditContext.customer(identity.userId(), identity.profileId(), identity.clientId(), identity.sessionId(), "WEB");
    }
    public static Runnable committedMarker() {
        CorporateAuditScope scope = CURRENT.get();
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        HttpServletRequest request = attributes instanceof ServletRequestAttributes servlet ? servlet.getRequest() : null;
        return () -> {
            if (scope != null) scope.committedOutcome = true;
            if (request != null) request.setAttribute(FAILURE_RECORDED, true);
        };
    }
    public static void recordFailure(AuditTrail audit, AuditContext context, String action, String operation,
            String resourceId, RuntimeException failure) {
        CorporateAuditScope scope = CURRENT.get();
        if (scope != null && (scope.failureRecorded || scope.committedOutcome)) return;
        // A communication error during commit can be ambiguous. Do not assert rollback.
        if (failure instanceof TransactionSystemException || failure instanceof HeuristicCompletionException) return;
        String reason = failure instanceof RegistryProblem problem ? problem.reason().name()
                : failure instanceof RequestFailure problem ? problem.code()
                : failure instanceof AccessDeniedException ? "ACCESS_DENIED"
                : failure instanceof DataAccessException ? "REGISTRY_UNAVAILABLE" : "REGISTRY_FAILURE";
        boolean denied = failure instanceof RegistryProblem || failure instanceof AccessDeniedException
                || (failure instanceof RequestFailure problem && problem.kind() != RequestFailure.Kind.UNAVAILABLE);
        try {
            audit.failure(context, action, operation, "CLIENT", resourceId, reason, denied);
            if (scope != null) scope.failureRecorded = true;
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)
                attributes.getRequest().setAttribute(FAILURE_RECORDED, true);
        } catch (RuntimeException recordingFailure) { failure.addSuppressed(recordingFailure); }
    }
    @Override public void close() { if (previous == null) CURRENT.remove(); else CURRENT.set(previous); }
}
