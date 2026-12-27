package ua.obs.corporate.web.security;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.PropagatingReceiverTracingObservationHandler;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.micrometer.tracing.otel.bridge.Slf4JEventListener;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcObservationAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.DeferredResult;
import ua.obs.corporate.application.access.AccessAuthentication;
import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.audit.AuditTrail;
import ua.obs.corporate.web.exception.GlobalExceptionHandler;
import ua.obs.corporate.web.telemetry.HttpRequestLoggingConfiguration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = HttpTelemetryIntegrationTest.TelemetryController.class)
@ContextConfiguration(classes = {HttpTelemetryIntegrationTest.TelemetryController.class,
        HttpTelemetryIntegrationTest.TracingConfiguration.class, CorporateHttpSecurity.class,
        HttpRequestLoggingConfiguration.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class,
        SecurityFilterAutoConfiguration.class, WebMvcObservationAutoConfiguration.class})
class HttpTelemetryIntegrationTest {
    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String PARENT_SPAN_ID = "00f067aa0ba902b7";
    private static final String TRACE_PARENT = "00-" + TRACE_ID + "-" + PARENT_SPAN_ID + "-01";
    private static final String PATH = "/api/web/v1/corporate/current/private-reference";

    @Autowired MockMvc mvc;
    @Autowired Tracer tracer;
    @Autowired CompletedSpans spans;
    @Autowired TelemetryController controller;
    @MockitoBean AccessAuthentication authentication;
    @MockitoBean AuditTrail audit;

    private final Logger requestLogger = (Logger) LoggerFactory.getLogger(
            "ua.obs.corporate.web.telemetry.HttpRequestLoggingFilter");
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>() {
        @Override
        protected void append(ILoggingEvent event) {
            event.prepareForDeferredProcessing();
            super.append(event);
        }
    };

    @BeforeEach
    void captureLogs() {
        logs.start();
        requestLogger.addAppender(logs);
        spans.completed.clear();
        AccessIdentity identity = new AccessIdentity(AccessAuthentication.Realm.CLIENT,
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        when(authentication.authenticate(any(), anyString())).thenReturn(identity);
    }

    @AfterEach
    void cleanUp() {
        requestLogger.detachAppender(logs);
        logs.stop();
        assertThat(tracer.currentSpan()).isNull();
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("spanId")).isNull();
    }

    @Test
    void completedRequestUsesInboundTraceAndServerSpanWithoutLoggingRequestData() throws Exception {
        MvcResult result = mvc.perform(get(PATH).servletPath(PATH)
                        .queryParam("pageToken", "private-query")
                        .header("Authorization", "Bearer private-access-token")
                        .header("traceparent", TRACE_PARENT))
                .andExpect(status().isOk()).andReturn();

        ILoggingEvent event = onlyRequestLog();
        assertThat(result.getResponse().getHeader("X-Trace-Id")).isEqualTo(TRACE_ID);
        assertTrace(event, TRACE_ID);
        assertThat(fields(event)).containsEntry("http.request.method", "GET")
                .containsEntry("http.route", "/api/web/v1/corporate/current/{reference}")
                .containsEntry("http.response.status_code", 200);
        assertThat(fields(event).toString()).doesNotContain("private-reference", "private-query", "private-access-token");
        assertThat((Long) fields(event).get("duration_ms")).isGreaterThanOrEqualTo(0);
        assertThat(spans.completed).hasSize(1);
        SpanData serverSpan = spans.completed.getFirst();
        assertThat(serverSpan.getTraceId()).isEqualTo(TRACE_ID);
        assertThat(serverSpan.getParentSpanId()).isEqualTo(PARENT_SPAN_ID);
        assertThat(serverSpan.getSpanId()).isEqualTo(event.getMDCPropertyMap().get("spanId"));
        assertThat(serverSpan.getAttributes().asMap().toString())
                .contains("/api/web/v1/corporate/current/{reference}")
                .doesNotContain("http.url", "private-reference", "private-query", "private-access-token");
    }

    @Test
    void authenticationRefusalIsLoggedInsideServerSpanBeforeMvcMatchesRoute() throws Exception {
        MvcResult result = mvc.perform(get(PATH).servletPath(PATH).header("traceparent", TRACE_PARENT))
                .andExpect(status().isUnauthorized()).andReturn();

        ILoggingEvent event = onlyRequestLog();
        assertThat(result.getResponse().getHeader("X-Trace-Id")).isEqualTo(TRACE_ID);
        assertTrace(event, TRACE_ID);
        assertThat(fields(event)).containsEntry("http.response.status_code", 401)
                .containsEntry("http.route", "UNMATCHED");
    }

    @Test
    void handledUnexpectedFailureKeepsTraceAndFinalStatus() throws Exception {
        String path = "/api/web/v1/corporate/failure";
        MvcResult result = mvc.perform(get(path).servletPath(path)
                        .header("Authorization", "Bearer private-access-token").header("traceparent", TRACE_PARENT))
                .andExpect(status().isInternalServerError()).andReturn();

        ILoggingEvent event = onlyRequestLog();
        assertThat(result.getResponse().getHeader("X-Trace-Id")).isEqualTo(TRACE_ID);
        assertTrace(event, TRACE_ID);
        assertThat(fields(event)).containsEntry("http.response.status_code", 500)
                .containsEntry("http.route", "/api/web/v1/corporate/failure");
        assertThat(event.getFormattedMessage()).doesNotContain("private-failure");
    }

    @Test
    void independentRequestsGenerateDistinctTraceIdsAndDoNotReuseInboundScope() throws Exception {
        mvc.perform(get(PATH).servletPath(PATH).header("traceparent", TRACE_PARENT))
                .andExpect(status().isUnauthorized());
        MvcResult result = mvc.perform(get(PATH).servletPath(PATH)).andExpect(status().isUnauthorized()).andReturn();

        assertThat(logs.list).hasSize(2);
        String generatedTrace = result.getResponse().getHeader("X-Trace-Id");
        assertThat(generatedTrace).matches("[0-9a-f]{32}").isNotEqualTo(TRACE_ID);
        assertTrace(logs.list.get(1), generatedTrace);
    }

    @Test
    void asynchronousCompletionRestoresCapturedServerIdsAfterRequestScopeHasClosed() throws Exception {
        String path = "/actuator/health/readiness";
        MvcResult started = mvc.perform(get(path).servletPath(path).header("traceparent", TRACE_PARENT))
                .andExpect(request().asyncStarted()).andReturn();

        assertThat(started.getResponse().getHeader("X-Trace-Id")).isEqualTo(TRACE_ID);
        assertThat(logs.list).isEmpty();
        assertThat(spans.completed).isEmpty();
        assertThat(tracer.currentSpan()).isNull();
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("spanId")).isNull();

        controller.pending.get().setResult(ResponseEntity.status(503).body("unavailable"));
        mvc.perform(asyncDispatch(started)).andExpect(status().isServiceUnavailable());

        ILoggingEvent event = onlyRequestLog();
        assertTrace(event, TRACE_ID);
        assertThat(fields(event)).containsEntry("http.response.status_code", 503)
                .containsEntry("http.route", path);
        assertThat(spans.completed).hasSize(1);
        SpanData serverSpan = spans.completed.getFirst();
        assertThat(serverSpan.getTraceId()).isEqualTo(TRACE_ID);
        assertThat(serverSpan.getParentSpanId()).isEqualTo(PARENT_SPAN_ID);
        assertThat(serverSpan.getSpanId()).isEqualTo(event.getMDCPropertyMap().get("spanId"));
        assertThat(tracer.currentSpan()).isNull();
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("spanId")).isNull();
    }

    private ILoggingEvent onlyRequestLog() {
        assertThat(logs.list).hasSize(1);
        ILoggingEvent event = logs.list.getFirst();
        assertThat(fields(event)).containsEntry("event", "http.server.request.completed");
        return event;
    }

    private static void assertTrace(ILoggingEvent event, String expectedTrace) {
        assertThat(event.getMDCPropertyMap()).containsEntry("traceId", expectedTrace);
        assertThat(event.getMDCPropertyMap().get("spanId")).matches("[0-9a-f]{16}").isNotEqualTo(PARENT_SPAN_ID);
    }

    private static Map<String, Object> fields(ILoggingEvent event) {
        return event.getKeyValuePairs().stream().collect(Collectors.toMap(pair -> pair.key, pair -> pair.value));
    }

    @RestController
    static class TelemetryController {
        final AtomicReference<DeferredResult<ResponseEntity<String>>> pending = new AtomicReference<>();

        @GetMapping("/api/web/v1/corporate/current/{reference}")
        String read() {
            return "ok";
        }

        @GetMapping("/api/web/v1/corporate/failure")
        String fail() {
            throw new IllegalStateException("private-failure");
        }

        @GetMapping("/actuator/health/readiness")
        DeferredResult<ResponseEntity<String>> asynchronousReadiness() {
            DeferredResult<ResponseEntity<String>> result = new DeferredResult<>();
            pending.set(result);
            return result;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TracingConfiguration {
        @Bean
        CompletedSpans completedSpans() {
            return new CompletedSpans();
        }

        @Bean(destroyMethod = "close")
        SdkTracerProvider traceProvider(CompletedSpans spans) {
            return SdkTracerProvider.builder().addSpanProcessor(spans).build();
        }

        @Bean
        OpenTelemetry telemetry(SdkTracerProvider provider) {
            return OpenTelemetrySdk.builder().setTracerProvider(provider)
                    .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance())).build();
        }

        @Bean
        OtelTracer.EventPublisher traceEvents() {
            Slf4JEventListener listener = new Slf4JEventListener();
            return listener::onEvent;
        }

        @Bean
        Tracer tracer(OpenTelemetry telemetry, OtelTracer.EventPublisher events) {
            return new OtelTracer(telemetry.getTracer("http-telemetry-test"), new OtelCurrentTraceContext(), events);
        }

        @Bean
        ObservationRegistry observations(OpenTelemetry telemetry, Tracer tracer) {
            ObservationRegistry registry = ObservationRegistry.create();
            OtelPropagator propagator = new OtelPropagator(telemetry.getPropagators(), telemetry.getTracer("http-telemetry-test"));
            registry.observationConfig().observationHandler(new PropagatingReceiverTracingObservationHandler<>(tracer, propagator));
            return registry;
        }
    }

    static class CompletedSpans implements SpanProcessor {
        final List<SpanData> completed = new CopyOnWriteArrayList<>();

        @Override
        public void onStart(io.opentelemetry.context.Context parent, ReadWriteSpan span) { }

        @Override
        public boolean isStartRequired() {
            return false;
        }

        @Override
        public void onEnd(ReadableSpan span) {
            completed.add(span.toSpanData());
        }

        @Override
        public boolean isEndRequired() {
            return true;
        }
    }
}
