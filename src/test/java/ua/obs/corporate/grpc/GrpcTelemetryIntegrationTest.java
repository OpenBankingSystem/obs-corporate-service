package ua.obs.corporate.grpc;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.NettyChannelBuilder;
import io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;
import io.micrometer.context.ContextRegistry;
import io.micrometer.core.instrument.binder.grpc.ObservationGrpcClientInterceptor;
import io.micrometer.core.instrument.binder.grpc.ObservationGrpcServerInterceptor;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.contextpropagation.ObservationThreadLocalAccessor;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import io.micrometer.tracing.handler.PropagatingReceiverTracingObservationHandler;
import io.micrometer.tracing.handler.PropagatingSenderTracingObservationHandler;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.micrometer.tracing.otel.bridge.Slf4JEventListener;
import io.netty.handler.ssl.ClientAuth;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.grpc.client.autoconfigure.GrpcClientObservationAutoConfiguration;
import org.springframework.boot.grpc.server.autoconfigure.GrpcServerObservationAutoConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.internal.ApplicationContextBeanLookupUtils;
import org.springframework.grpc.server.GlobalServerInterceptor;
import ua.obs.corporate.api.v1.CorporateClient;
import ua.obs.corporate.api.v1.CorporateClientServiceGrpc;
import ua.obs.corporate.api.v1.ReadClientRequest;
import ua.obs.corporate.application.access.AccessAuthentication.Realm;
import ua.obs.corporate.audit.AuditTrail;
import ua.obs.corporate.grpc.security.CorporateWorkloadGuard;
import ua.obs.corporate.infrastructure.integration.ExternalCalls;
import ua.obs.corporate.infrastructure.integration.GrpcChannelAccess;
import ua.obs.corporate.infrastructure.integration.HttpDependencyProperties;
import ua.obs.corporate.infrastructure.integration.authwire.AccessContextServiceGrpc;
import ua.obs.corporate.infrastructure.integration.authwire.ResolveAccessContextRequest;
import ua.obs.corporate.infrastructure.integration.authwire.ResolveAccessContextResponse;
import ua.obs.corporate.support.TestCredentials;
import ua.obs.corporate.support.TestPki;
import ua.obs.corporate.wire.WorkloadPermissions;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;

/** Real mTLS calls verify Spring's interceptors, our manual channels and virtual-thread context together. */
@SpringBootTest(classes = GrpcTelemetryIntegrationTest.TracingConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class GrpcTelemetryIntegrationTest {
    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String REMOTE_SPAN_ID = "00f067aa0ba902b7";
    private static final String USER_ID = "019d0100-0000-7000-8000-000000000001";
    private static final String TOKEN = "private-access-token-must-not-appear";
    private final List<SpanData> exported = new CopyOnWriteArrayList<>();
    private final CapturingAppender logs = new CapturingAppender();
    private final AtomicReference<SpanContext> corporateSpan = new AtomicReference<>();
    private final AtomicReference<SpanContext> dependencySpan = new AtomicReference<>();
    private final AtomicReference<String> dependencyTraceparent = new AtomicReference<>();
    private TestPki pki;
    private SdkTracerProvider sdk;
    private AnnotationConfigApplicationContext context;
    private ObservationRegistry previousObservationRegistry;
    private ExternalCalls externalCalls;
    private GrpcChannelAccess access;
    private Server server;
    private ManagedChannel caller;
    @Autowired OtelTracer.EventPublisher publisher;

    @BeforeEach
    void prepare() throws Exception {
        pki = new TestPki();
        sdk = SdkTracerProvider.builder().setSampler(Sampler.alwaysOn())
                .addSpanProcessor(SimpleSpanProcessor.create(new SpanExporter() {
                    @Override public CompletableResultCode export(Collection<SpanData> spans) {
                        exported.addAll(spans);
                        return CompletableResultCode.ofSuccess();
                    }
                    @Override public CompletableResultCode flush() { return CompletableResultCode.ofSuccess(); }
                    @Override public CompletableResultCode shutdown() { return CompletableResultCode.ofSuccess(); }
                })).build();
        io.opentelemetry.api.trace.Tracer otel = sdk.get("corporate-grpc-telemetry-test");
        Tracer tracer = new OtelTracer(otel, new OtelCurrentTraceContext(), publisher);
        OtelPropagator propagator = new OtelPropagator(
                ContextPropagators.create(W3CTraceContextPropagator.getInstance()), otel);
        ObservationRegistry registry = ObservationRegistry.create();
        context = new AnnotationConfigApplicationContext();
        context.registerBean(Tracer.class, () -> tracer);
        context.registerBean(ObservationRegistry.class, () -> registry);
        context.registerBean(GrpcCompletionLogging.class);
        context.registerBean(CorporateWorkloadGuard.class, () -> new CorporateWorkloadGuard(
                new WorkloadPermissions(Set.of("spiffe://corporate.test/writer"), Set.of(), Set.of()), mock(AuditTrail.class)));
        // Use the actual auto-configured beans, instead of recreating production interceptors in the test.
        context.register(GrpcServerObservationAutoConfiguration.class, GrpcClientObservationAutoConfiguration.class);
        context.refresh();
        registry.observationConfig().observationHandler(new ObservationHandler.FirstMatchingCompositeObservationHandler(
                        new PropagatingReceiverTracingObservationHandler<>(tracer, propagator),
                        new PropagatingSenderTracingObservationHandler<>(tracer, propagator),
                        new DefaultTracingObservationHandler(tracer)))
                .observationHandler(context.getBean(GrpcCompletionLogging.class));
        ObservationThreadLocalAccessor accessor = ObservationThreadLocalAccessor.getInstance();
        previousObservationRegistry = accessor.getObservationRegistry();
        accessor.setObservationRegistry(registry);
        ContextRegistry.getInstance().registerThreadLocalAccessor(accessor);
        logs.start();
        ((Logger) LoggerFactory.getLogger(GrpcCompletionLogging.class)).addAppender(logs);
        externalCalls = new ExternalCalls();
        List<ServerInterceptor> corporateInterceptors = ApplicationContextBeanLookupUtils.getBeansWithAnnotation(
                context, ServerInterceptor.class, GlobalServerInterceptor.class);
        assertThat(corporateInterceptors).containsExactly(context.getBean(ObservationGrpcServerInterceptor.class),
                context.getBean(CorporateWorkloadGuard.class));
        server = NettyServerBuilder.forPort(0)
                .sslContext(GrpcSslContexts.forServer(pki.writer.certificate().toFile(), pki.writer.privateKey().toFile())
                        .trustManager(pki.authority.toFile()).clientAuth(ClientAuth.REQUIRE).build())
                .addService(ServerInterceptors.interceptForward(new CorporateClientServiceGrpc.CorporateClientServiceImplBase() {
                    @Override public void readClient(ReadClientRequest request, StreamObserver<CorporateClient> response) {
                        corporateSpan.set(io.opentelemetry.api.trace.Span.current().getSpanContext());
                        access.authenticate(Realm.BANK, TOKEN);
                        response.onNext(CorporateClient.newBuilder().setClientId(USER_ID).build());
                        response.onCompleted();
                    }
                }, corporateInterceptors))
                .addService(ServerInterceptors.interceptForward(new AccessContextServiceGrpc.AccessContextServiceImplBase() {
                    @Override public void resolveAccessContext(ResolveAccessContextRequest request,
                                                                StreamObserver<ResolveAccessContextResponse> response) {
                        assertThat(request.getAccessToken()).isEqualTo(TOKEN);
                        dependencySpan.set(io.opentelemetry.api.trace.Span.current().getSpanContext());
                        response.onNext(ResolveAccessContextResponse.newBuilder().setUserId(USER_ID).setSessionId(USER_ID).build());
                        response.onCompleted();
                    }
                }, context.getBean(ObservationGrpcServerInterceptor.class), new ServerInterceptor() {
                    @Override public <Q, A> io.grpc.ServerCall.Listener<Q> interceptCall(io.grpc.ServerCall<Q, A> call,
                            Metadata metadata, io.grpc.ServerCallHandler<Q, A> next) {
                        dependencyTraceparent.set(metadata.get(Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER)));
                        return next.startCall(call, metadata);
                    }
                }))
                .build().start();
        String target = "localhost:" + server.getPort();
        access = new GrpcChannelAccess(new HttpDependencyProperties(null, null, target, target,
                pki.writer.certificate().toString(), pki.writer.privateKey().toString(), pki.authority.toString()),
                externalCalls, context.getBean(ObservationGrpcClientInterceptor.class));
    }

    @AfterEach
    void release() throws Exception {
        if (caller != null) caller.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        if (access != null) access.close();
        if (externalCalls != null) externalCalls.close();
        if (server != null) server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        ((Logger) LoggerFactory.getLogger(GrpcCompletionLogging.class)).detachAppender(logs);
        logs.stop();
        ObservationThreadLocalAccessor.getInstance().setObservationRegistry(previousObservationRegistry);
        if (context != null) context.close();
        if (sdk != null) sdk.close();
        if (pki != null) pki.close();
    }

    @Test
    void continuesW3cTraceThroughServerVirtualThreadDependencyClientAndCompletionLogs() throws Exception {
        CorporateClientServiceGrpc.CorporateClientServiceBlockingStub client = client(pki.writer);
        assertThat(client.readClient(ReadClientRequest.newBuilder().setClientId("private-request-body").build()).getClientId())
                .isEqualTo(USER_ID);
        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
            assertThat(exported).hasSize(3);
            assertThat(logs.events).hasSize(3);
        });
        assertThat(corporateSpan.get().getTraceId()).isEqualTo(TRACE_ID);
        assertThat(dependencySpan.get().getTraceId()).isEqualTo(TRACE_ID);
        SpanData incoming = span(corporateSpan.get().getSpanId());
        SpanData outgoing = exported.stream().filter(span -> span.getKind() == SpanKind.CLIENT).findFirst().orElseThrow();
        SpanData dependency = span(dependencySpan.get().getSpanId());
        assertThat(incoming.getKind()).isEqualTo(SpanKind.SERVER);
        assertThat(incoming.getParentSpanId()).isEqualTo(REMOTE_SPAN_ID);
        assertThat(outgoing.getParentSpanId()).isEqualTo(incoming.getSpanId());
        assertThat(dependency.getKind()).isEqualTo(SpanKind.SERVER);
        assertThat(dependency.getParentSpanId()).isEqualTo(outgoing.getSpanId());
        assertThat(dependencyTraceparent.get()).isEqualTo("00-" + TRACE_ID + "-" + outgoing.getSpanId() + "-01");
        assertThat(logs.events).allSatisfy(event -> {
            Map<String, Object> fields = fields(event);
            assertThat(event.getMDCPropertyMap().get("traceId")).isEqualTo(TRACE_ID);
            assertThat(event.getMDCPropertyMap().get("spanId")).isIn(exported.stream().map(SpanData::getSpanId).toList());
            assertThat(fields.get("rpc.grpc.status_code")).isEqualTo(Status.Code.OK.value());
            assertThat(event.getFormattedMessage() + fields).doesNotContain(TOKEN, "private-request-body");
        });
        assertThat(logs.contexts).allSatisfy(span -> assertThat(span.getTraceId()).isEqualTo(TRACE_ID));
        assertThat(logs.contexts).extracting(SpanContext::getSpanId)
                .containsExactlyInAnyOrderElementsOf(exported.stream().map(SpanData::getSpanId).toList());
        assertThat(exported).allSatisfy(span -> assertThat(span.getAttributes().toString()).doesNotContain(TOKEN, "private-request-body"));
        // A following task must not inherit the request that has already completed.
        assertThat(externalCalls.call(() -> io.opentelemetry.api.trace.Span.current().getSpanContext().isValid())).isFalse();
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("spanId")).isNull();
    }

    @Test
    void workloadRefusalsAreTracedAndLoggedBeforeAnyApplicationOrDependencyCall() throws Exception {
        CorporateClientServiceGrpc.CorporateClientServiceBlockingStub client = client(pki.stranger);
        assertThatThrownBy(() -> client.readClient(ReadClientRequest.getDefaultInstance()))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        failure -> assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.PERMISSION_DENIED));
        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
            assertThat(exported).hasSize(1);
            assertThat(logs.events).hasSize(1);
        });
        assertThat(corporateSpan.get()).isNull();
        assertThat(dependencySpan.get()).isNull();
        assertThat(exported.getFirst().getTraceId()).isEqualTo(TRACE_ID);
        assertThat(exported.getFirst().getParentSpanId()).isEqualTo(REMOTE_SPAN_ID);
        assertThat(fields(logs.events.getFirst())).containsEntry("traceId", TRACE_ID)
                .containsEntry("spanId", exported.getFirst().getSpanId())
                .containsEntry("rpc.grpc.status_code", Status.Code.PERMISSION_DENIED.value());
    }

    private CorporateClientServiceGrpc.CorporateClientServiceBlockingStub client(TestCredentials credentials) throws Exception {
        Metadata headers = new Metadata();
        headers.put(Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER), "00-" + TRACE_ID + "-" + REMOTE_SPAN_ID + "-01");
        caller = NettyChannelBuilder.forAddress("localhost", server.getPort())
                .sslContext(GrpcSslContexts.forClient().trustManager(pki.authority.toFile())
                        .keyManager(credentials.certificate().toFile(), credentials.privateKey().toFile()).build())
                .intercept(MetadataUtils.newAttachHeadersInterceptor(headers)).build();
        return CorporateClientServiceGrpc.newBlockingStub(caller).withDeadlineAfter(5, TimeUnit.SECONDS);
    }

    private SpanData span(String id) {
        return exported.stream().filter(span -> span.getSpanId().equals(id)).findFirst().orElseThrow();
    }

    private static Map<String, Object> fields(ILoggingEvent event) {
        Map<String, Object> fields = new HashMap<>(event.getMDCPropertyMap());
        event.getKeyValuePairs().forEach(pair -> fields.put(pair.key, pair.value));
        return fields;
    }

    @Configuration(proxyBeanMethods = false)
    static class TracingConfiguration {
        @Bean
        OtelTracer.EventPublisher traceEvents() {
            Slf4JEventListener listener = new Slf4JEventListener();
            return listener::onEvent;
        }
    }

    private static final class CapturingAppender extends AppenderBase<ILoggingEvent> {
        final List<ILoggingEvent> events = new CopyOnWriteArrayList<>();
        final List<SpanContext> contexts = new CopyOnWriteArrayList<>();
        @Override protected void append(ILoggingEvent event) {
            event.prepareForDeferredProcessing();
            contexts.add(io.opentelemetry.api.trace.Span.current().getSpanContext());
            events.add(event);
        }
    }
}
