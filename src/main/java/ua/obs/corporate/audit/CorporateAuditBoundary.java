package ua.obs.corporate.audit;

import java.util.UUID;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.journal.AuditedClientMutation;
import ua.obs.corporate.application.journal.ClientChange;

/** Outer failure boundary; success insertion remains explicitly inside the registry transaction. */
@Aspect
@Component
@Order(-1000)
public class CorporateAuditBoundary {
    private final AuditTrail audit;
    public CorporateAuditBoundary(AuditTrail audit) { this.audit = audit; }
    @Around(value = "@annotation(mutation)", argNames = "invocation,mutation")
    public Object mutate(ProceedingJoinPoint invocation, AuditedClientMutation mutation) throws Throwable {
        Object[] args = invocation.getArgs();
        AuditContext context = args[0] instanceof AccessIdentity identity ? CorporateAuditScope.identity(identity)
                : CorporateAuditScope.context((String) args[0]);
        ClientChange change = mutation.value();
        String resourceId = args.length > 3 && args[3] instanceof UUID id ? id.toString() : null;
        // Nested registry calls reuse the outer request scope and its failure marker.
        if (args[0] instanceof AccessIdentity) {
            try (CorporateAuditScope scope = CorporateAuditScope.open(context)) { return execute(invocation, context, change, resourceId); }
        }
        return execute(invocation, context, change, resourceId);
    }
    private Object execute(ProceedingJoinPoint invocation, AuditContext context, ClientChange change, String resourceId) throws Throwable {
        try { return invocation.proceed(); }
        catch (RuntimeException failure) {
            CorporateAuditScope.recordFailure(audit, context, change.auditAction(), change.auditOperation(), resourceId, failure);
            throw failure;
        }
    }
}
