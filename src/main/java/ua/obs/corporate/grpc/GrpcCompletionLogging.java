package ua.obs.corporate.grpc;

import io.grpc.Status;
import io.micrometer.core.instrument.binder.grpc.GrpcClientObservationContext;
import io.micrometer.core.instrument.binder.grpc.GrpcServerObservationContext;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.TracingObservationHandler.TracingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/** Logs the outcome of Micrometer's existing gRPC observations without inspecting payloads. */
@Component
public final class GrpcCompletionLogging implements ObservationHandler<Observation.Context> {
    private static final Logger LOG = LoggerFactory.getLogger(GrpcCompletionLogging.class);
    private static final Object STARTED = new Object();
    private final ObjectProvider<Tracer> tracers;

    public GrpcCompletionLogging(ObjectProvider<Tracer> tracers) {
        this.tracers = tracers;
    }

    @Override
    public boolean supportsContext(Observation.Context context) {
        return context instanceof GrpcServerObservationContext || context instanceof GrpcClientObservationContext;
    }

    @Override
    public void onStart(Observation.Context context) {
        context.put(STARTED, System.nanoTime());
    }

    @Override
    public void onStop(Observation.Context context) {
        TracingContext tracing = context.get(TracingContext.class);
        Span span = tracing == null ? null : tracing.getSpan();
        Tracer tracer = tracers.getIfAvailable();
        // Client completion runs on a transport callback. Reopen the existing span
        // so both structured console logs and the OTLP appender carry its context.
        if (tracer != null && span != null) {
            try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
                log(context);
            }
        } else {
            log(context);
        }
    }

    private void log(Observation.Context context) {
        String direction;
        String service;
        String method;
        Status.Code status;
        if (context instanceof GrpcServerObservationContext server) {
            direction = "server";
            service = server.getServiceName();
            method = server.getMethodName();
            status = server.isCancelled() ? Status.Code.CANCELLED : server.getStatusCode();
        } else {
            GrpcClientObservationContext client = (GrpcClientObservationContext) context;
            direction = "client";
            service = client.getServiceName();
            method = client.getMethodName();
            status = client.getStatusCode();
        }
        if (status == null) status = Status.Code.UNKNOWN;
        Long started = context.get(STARTED);
        long duration = started == null ? 0 : TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        (status == Status.Code.OK ? LOG.atInfo() : LOG.atWarn())
                .addKeyValue("event", "grpc." + direction + ".call.completed")
                .addKeyValue("rpc.system", "grpc")
                .addKeyValue("rpc.direction", direction)
                .addKeyValue("rpc.service", service)
                .addKeyValue("rpc.method", method)
                .addKeyValue("rpc.grpc.status_code", status.value())
                .addKeyValue("duration_ms", duration)
                .log("gRPC call completed");
    }
}
