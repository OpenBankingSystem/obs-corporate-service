package ua.obs.corporate.infrastructure.telemetry;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.micrometer.tracing.otel.bridge.Slf4JEventListener;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ua.obs.corporate.api.v1.CorporateClient;
import ua.obs.corporate.api.v1.ReadClientRequest;
import ua.obs.corporate.application.port.ClientOnboardingUseCases;
import ua.obs.corporate.audit.AuditContext;
import ua.obs.corporate.audit.AuditEventFactory;
import ua.obs.messaging.AuditOutboxRelay;
import ua.obs.messaging.AuditOutboxStore;
import ua.obs.corporate.audit.AuditTrail;
import ua.obs.corporate.domain.model.Client;
import ua.obs.corporate.messaging.OnboardingCommandHandler;
import ua.obs.corporate.wire.ClientWireMapper;
import ua.obs.corporate.wire.WorkloadPermissions;
import ua.obs.messaging.MessageHandler;
import ua.obs.messaging.MessagingProperties;
import ua.obs.messaging.MessagingWorker;
import ua.obs.messaging.ReliableKafkaStore;
import ua.obs.messaging.ReliableMessage;
import ua.obs.messaging.ReliableMessages;

@SpringBootTest(classes = AsyncTelemetryTest.TracingConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class AsyncTelemetryTest {
    private static final String CALLER = "spiffe://obs.test/onboarding";
    @Autowired Tracer tracer;
    @Autowired ObjectProvider<Tracer> tracers;
    @Autowired CollectingExporter exporter;
    private final List<LogCapture> captures = new ArrayList<>();

    @BeforeEach void clear() { exporter.spans.clear(); }
    @AfterEach void cleanup() {
        captures.forEach(LogCapture::close);
        assertThat(tracer.currentSpan()).isNull();
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("spanId")).isNull();
    }

    @Test void onboardingRunsUnderAChildSpanAndLogsBothIds() {
        ClientOnboardingUseCases onboarding = mock(ClientOnboardingUseCases.class);
        ClientWireMapper mapper = mock(ClientWireMapper.class);
        UUID clientId = UUID.randomUUID();
        Client client = mock(Client.class);
        when(mapper.clientId(clientId.toString())).thenReturn(clientId);
        when(mapper.client(client)).thenReturn(CorporateClient.getDefaultInstance());
        AtomicReference<String> childId = new AtomicReference<>();
        when(onboarding.activeClient(clientId)).thenAnswer(invocation -> {
            childId.set(tracer.currentSpan().context().spanId());
            assertThat(MDC.get("traceId")).isEqualTo(tracer.currentSpan().context().traceId());
            assertThat(MDC.get("spanId")).isEqualTo(childId.get());
            return client;
        });
        ReliableMessage command = command("CORPORATE_VALIDATE");
        LogCapture log = capture(OnboardingCommandHandler.class);
        Span parent = tracer.nextSpan().name("worker").start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(parent)) {
            assertThat(handler(onboarding, mapper).handle(command,
                    ReadClientRequest.newBuilder().setClientId(clientId.toString()).build().toByteArray()).outcome()).isEqualTo("SUCCESS");
            assertThat(tracer.currentSpan().context().spanId()).isEqualTo(parent.context().spanId());
        } finally { parent.end(); }
        SpanData span = span("corporate.onboarding.process");
        assertThat(span.getTraceId()).isEqualTo(parent.context().traceId()).matches("[0-9a-f]{32}");
        assertThat(span.getParentSpanId()).isEqualTo(parent.context().spanId());
        assertThat(span.getSpanId()).isEqualTo(childId.get()).isNotEqualTo(parent.context().spanId());
        assertThat(span.getAttributes().get(AttributeKey.stringKey("messaging.message.id"))).isEqualTo(command.messageId());
        assertCorrelated(log.events.getFirst(), span);
    }

    @Test void retryHasSafeErrorTelemetryAndDoesNotLeakTheExceptionMessage() {
        ClientOnboardingUseCases onboarding = mock(ClientOnboardingUseCases.class);
        ClientWireMapper mapper = mock(ClientWireMapper.class);
        UUID clientId = UUID.randomUUID();
        when(mapper.clientId(clientId.toString())).thenReturn(clientId);
        when(onboarding.activeClient(clientId)).thenThrow(new IllegalStateException("private SQL with customer data"));
        LogCapture log = capture(OnboardingCommandHandler.class);
        assertThatThrownBy(() -> handler(onboarding, mapper).handle(command("CORPORATE_VALIDATE"),
                ReadClientRequest.newBuilder().setClientId(clientId.toString()).build().toByteArray()))
                .hasMessage("CORPORATE_COMMAND_RETRY").hasNoCause();
        SpanData span = span("corporate.onboarding.process");
        assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(span.getAttributes().get(AttributeKey.stringKey("messaging.outcome"))).isEqualTo("RETRY");
        assertThat(span.getEvents().toString()).doesNotContain("private SQL", "customer data");
        assertThat(log.events).hasSize(1);
        assertThat(log.events.getFirst().getFormattedMessage()).doesNotContain("private SQL", "customer data", CALLER);
        assertCorrelated(log.events.getFirst(), span);
    }

    @Test void unsupportedOperationIsNeverCopiedToTelemetry() {
        ClientOnboardingUseCases onboarding = mock(ClientOnboardingUseCases.class);
        ClientWireMapper mapper = mock(ClientWireMapper.class);
        LogCapture log = capture(OnboardingCommandHandler.class);
        assertThat(handler(onboarding, mapper).handle(command("private payload or token"), new byte[0]).outcome()).isEqualTo("REJECTED");
        assertThat(span("corporate.onboarding.process").getAttributes().get(AttributeKey.stringKey("messaging.operation"))).isEqualTo("UNSUPPORTED");
        assertThat(log.events.getFirst().getFormattedMessage()).doesNotContain("private payload", "token");
        verifyNoInteractions(onboarding, mapper);
    }

    @Test void workerFailureLogStaysInsideTheBackgroundSpan() {
        ReliableKafkaStore store = mock(ReliableKafkaStore.class);
        MessageHandler handler = mock(MessageHandler.class);
        when(store.processOne(handler)).thenThrow(new IllegalStateException("private connection details"));
        AspectJProxyFactory proxy = new AspectJProxyFactory(new MessagingWorker(store, handler, new MessagingProperties()));
        proxy.addAspect(new MessagingJobTracing(tracers));
        LogCapture log = capture(MessagingWorker.class);
        ((MessagingWorker) proxy.getProxy()).processPending();
        assertThat(log.events).hasSize(1);
        assertThat(log.events.getFirst().getFormattedMessage()).doesNotContain("private connection details");
        assertCorrelated(log.events.getFirst(), span("corporate.messaging.process"));
    }

    @Test void auditRelayRetryLogAndKafkaSendUseTheRelaySpan() {
        AuditOutboxStore outbox = mock(AuditOutboxStore.class);
        @SuppressWarnings("unchecked") KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        AuditOutboxStore.Delivery row = new AuditOutboxStore.Delivery(UUID.randomUUID(), "private actor key", "private event", UUID.randomUUID(), 1);
        when(outbox.claim(anyInt(), anyLong())).thenReturn(List.of(row));
        when(kafka.send(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            assertThat(tracer.currentSpan()).isNotNull();
            assertThat(MDC.get("spanId")).isEqualTo(tracer.currentSpan().context().spanId());
            return CompletableFuture.failedFuture(new IllegalStateException("private broker details"));
        });
        LogCapture log = capture(AuditOutboxRelay.class);
        new AuditOutboxRelay(outbox, kafka, 100, 1000, tracer, "corporate.audit.publish").publishPending();
        verify(outbox).retry(row);
        assertThat(log.events).hasSize(1);
        assertThat(log.events.getFirst().getFormattedMessage()).doesNotContain("private actor key", "private event", "private broker details");
        SpanData span = span("corporate.audit.publish");
        assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertCorrelated(log.events.getFirst(), span);
    }

    @Test void auditSuccessPersistsTheActiveTraceId() {
        AuditOutboxStore outbox = mock(AuditOutboxStore.class);
        AuditTrail audit = new AuditTrail(new AuditEventFactory("obs-corporate-service"), outbox, tracer);
        Span request = tracer.nextSpan().name("request").start();
        TransactionSynchronizationManager.initSynchronization();
        try (Tracer.SpanInScope ignored = tracer.withSpan(request)) {
            audit.success(AuditContext.system("corporate-test"), "CLIENT_STATE_CHANGED", "UPDATE", null, null, null);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            request.end();
        }
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(outbox).append(any(), any(), payload.capture());
        assertThat(payload.getValue()).contains("\"traceId\":\"" + request.context().traceId() + "\"");
    }

    @Test void auditFailureRetainsTraceIdAfterTheRequestScopeHasClosed() {
        AuditOutboxStore outbox = mock(AuditOutboxStore.class);
        doAnswer(invocation -> {
            TransactionSynchronizationManager.initSynchronization();
            try { ((Runnable) invocation.getArgument(0)).run(); }
            finally { TransactionSynchronizationManager.clearSynchronization(); }
            return null;
        }).when(outbox).independently(any());
        AuditTrail audit = new AuditTrail(new AuditEventFactory("obs-corporate-service"), outbox, tracer);
        Span request = tracer.nextSpan().name("request").start();
        List<TransactionSynchronization> callbacks;
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try (Tracer.SpanInScope ignored = tracer.withSpan(request)) {
            audit.failure(AuditContext.system("corporate-test"), "CLIENT_STATE_CHANGED", "UPDATE", null, null, "REGISTRY_UNAVAILABLE", false);
            callbacks = TransactionSynchronizationManager.getSynchronizations();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
            request.end();
        }
        assertThat(tracer.currentSpan()).isNull();
        callbacks.forEach(callback -> callback.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(outbox).append(any(), any(), payload.capture());
        assertThat(payload.getValue()).contains("\"traceId\":\"" + request.context().traceId() + "\"");
    }

    private OnboardingCommandHandler handler(ClientOnboardingUseCases onboarding, ClientWireMapper mapper) {
        return new OnboardingCommandHandler(onboarding, mapper, new WorkloadPermissions(Set.of(CALLER), Set.of(CALLER), Set.of()), CALLER, tracer);
    }
    private static ReliableMessage command(String operation) {
        String id = ReliableMessages.newId().toString();
        return new ReliableMessage(id, ReliableMessages.newId().toString(), id, "onboarding", "corporate", operation, "COMMAND", "");
    }
    private SpanData span(String name) {
        return exporter.spans.stream().filter(span -> span.getName().equals(name)).findFirst().orElseThrow();
    }
    private LogCapture capture(Class<?> type) {
        LogCapture capture = new LogCapture((Logger) LoggerFactory.getLogger(type));
        captures.add(capture);
        return capture;
    }
    private static void assertCorrelated(ILoggingEvent event, SpanData span) {
        assertThat(event.getMDCPropertyMap()).containsEntry("traceId", span.getTraceId()).containsEntry("spanId", span.getSpanId());
        assertThat(span.getTraceId()).matches("[0-9a-f]{32}").isNotEqualTo("0".repeat(32));
        assertThat(span.getSpanId()).matches("[0-9a-f]{16}").isNotEqualTo("0".repeat(16));
    }

    static final class LogCapture extends AppenderBase<ILoggingEvent> implements AutoCloseable {
        final List<ILoggingEvent> events = new ArrayList<>();
        private final Logger logger;
        LogCapture(Logger logger) { this.logger = logger; start(); logger.addAppender(this); }
        @Override protected void append(ILoggingEvent event) { event.prepareForDeferredProcessing(); events.add(event); }
        @Override public void close() { logger.detachAppender(this); stop(); }
    }
    static final class CollectingExporter implements SpanExporter {
        final List<SpanData> spans = new ArrayList<>();
        @Override public CompletableResultCode export(Collection<SpanData> exported) { spans.addAll(exported); return CompletableResultCode.ofSuccess(); }
        @Override public CompletableResultCode flush() { return CompletableResultCode.ofSuccess(); }
        @Override public CompletableResultCode shutdown() { return CompletableResultCode.ofSuccess(); }
    }
    @Configuration(proxyBeanMethods = false)
    static class TracingConfiguration {
        @Bean CollectingExporter exporter() { return new CollectingExporter(); }
        @Bean SdkTracerProvider provider(CollectingExporter exporter) {
            return SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(exporter)).build();
        }
        @Bean OtelTracer.EventPublisher traceEvents() {
            Slf4JEventListener listener = new Slf4JEventListener();
            return listener::onEvent;
        }
        @Bean Tracer tracer(SdkTracerProvider provider, OtelTracer.EventPublisher publisher) {
            return new OtelTracer(provider.get("async-telemetry-test"), new OtelCurrentTraceContext(), publisher);
        }
    }
}
