package ua.obs.corporate.audit;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ua.obs.messaging.AuditOutboxStore;

/** Success is always appended inside the owner transaction, never after commit. */
@Component
public class AuditTrail {
    private final AuditEventFactory events;
    private final AuditOutboxStore outbox;
    private final Tracer tracer;
    @Autowired
    public AuditTrail(AuditEventFactory events, AuditOutboxStore outbox, ObjectProvider<Tracer> tracer) {
        this(events, outbox, tracer.getIfAvailable(() -> Tracer.NOOP));
    }
    public AuditTrail(AuditEventFactory events, AuditOutboxStore outbox, Tracer tracer) {
        this.events = events; this.outbox = outbox; this.tracer = tracer;
    }
    public AuditTrail(AuditEventFactory events, AuditOutboxStore outbox) { this(events, outbox, Tracer.NOOP); }
    public void success(AuditContext context, String action, String operation, String resourceType, String resourceId, Long revision) {
        outcome(context, action, operation, resourceType, resourceId, revision, "SUCCESS", null);
    }
    public void outcome(AuditContext context, String action, String operation, String resourceType, String resourceId,
            Long revision, String outcome, String reason) {
        AuditEventFactory.Serialized serialized = events.create(traced(context), action, operation, resourceType, resourceId, revision, outcome, reason);
        outbox.append(serialized.eventId(), serialized.key(), serialized.payload());
        Runnable committed = CorporateAuditScope.committedMarker();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) { if (status == STATUS_COMMITTED) committed.run(); }
        });
    }
    public void failure(AuditContext context, String action, String operation, String resourceType, String resourceId,
            String reason, boolean denied) {
        // Capture while the request/handler scope is still active: rollback callbacks may run later.
        AuditContext attributed = traced(context);
        Runnable record = () -> outbox.independently(() -> outcome(attributed, action, operation, resourceType,
                resourceId, null, denied ? "DENIED" : "FAILED", reason));
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            if (!TransactionSynchronizationManager.isSynchronizationActive())
                throw new IllegalStateException("AUDIT_FAILURE_REQUIRES_TRANSACTION_COMPLETION");
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    // UNKNOWN may have committed the success event: never invent a contradictory FAILED.
                    if (status == STATUS_ROLLED_BACK) record.run();
                }
            });
        } else record.run();
    }
    private AuditContext traced(AuditContext context) {
        if (context == null || context.traceId() != null) return context;
        Span current = tracer.currentSpan();
        if (current == null) return context;
        String traceId = current.context().traceId();
        return traceId != null && traceId.matches("[0-9a-f]{32}") && !traceId.equals("0".repeat(32))
                ? context.withTraceId(traceId) : context;
    }
}
