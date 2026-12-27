package ua.obs.corporate.infrastructure.telemetry;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Covers the durable messaging worker, including retry logs emitted after the handler returns. */
@Aspect
@Component
public class MessagingJobTracing {
    private final Tracer tracer;

    public MessagingJobTracing(ObjectProvider<Tracer> tracer) {
        this.tracer = tracer.getIfAvailable(() -> Tracer.NOOP);
    }

    @Around("execution(public void ua.obs.messaging.MessagingWorker.processPending()) || "
            + "execution(public void ua.obs.messaging.MessagingPublisher.publishPending())")
    public Object trace(ProceedingJoinPoint invocation) throws Throwable {
        String operation = invocation.getSignature().getName().equals("processPending") ? "process" : "publish";
        Span span = tracer.nextSpan().name("corporate.messaging." + operation).start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            span.tag("messaging.system", "kafka");
            return invocation.proceed();
        } catch (Throwable failure) {
            span.tag("error.type", failure.getClass().getSimpleName());
            span.error(new IllegalStateException("MESSAGING_JOB_FAILED"));
            throw failure;
        } finally {
            span.end();
        }
    }
}
