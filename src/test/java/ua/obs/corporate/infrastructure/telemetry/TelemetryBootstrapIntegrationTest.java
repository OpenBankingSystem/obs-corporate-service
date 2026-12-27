package ua.obs.corporate.infrastructure.telemetry;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.ConsoleAppender;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.registry.otlp.OtlpMeterRegistry;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.Ordered;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.AbstractTestExecutionListener;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import ua.obs.corporate.CorporateApplication;
import ua.obs.corporate.support.TestPki;

import static org.assertj.core.api.Assertions.assertThat;
import static ua.obs.corporate.infrastructure.telemetry.OtlpLoggingIntegrationTest.fields;

/** Exercises production auto-configuration, Logback installation and all three OTLP signals together. */
@SpringBootTest(classes = CorporateApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestExecutionListeners(listeners = TelemetryBootstrapIntegrationTest.ResourceCleanup.class,
        mergeMode = TestExecutionListeners.MergeMode.MERGE_WITH_DEFAULTS)
class TelemetryBootstrapIntegrationTest {
    private static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final Map<String, BlockingQueue<byte[]>> SIGNALS = new ConcurrentHashMap<>();
    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    private static final TestPki PKI;
    private static final HttpServer COLLECTOR;
    static {
        try {
            PKI = new TestPki();
            COLLECTOR = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            for (String signal : List.of("logs", "traces", "metrics")) {
                BlockingQueue<byte[]> batches = new LinkedBlockingQueue<>();
                SIGNALS.put(signal, batches);
                COLLECTOR.createContext("/v1/" + signal, exchange -> {
                    batches.add(exchange.getRequestBody().readAllBytes());
                    exchange.sendResponseHeaders(200, 0);
                    exchange.getResponseBody().close();
                    exchange.close();
                });
            }
            COLLECTOR.start();
            DATABASE.start();
        } catch (Exception failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
        properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
        properties.add("spring.grpc.server.port", () -> 0);
        properties.add("spring.ssl.bundle.pem.corporate-server.keystore.certificate", () -> PKI.writer.certificate().toString());
        properties.add("spring.ssl.bundle.pem.corporate-server.keystore.private-key", () -> PKI.writer.privateKey().toString());
        properties.add("spring.ssl.bundle.pem.corporate-server.truststore.certificate", () -> PKI.authority.toString());
        properties.add("corporate.cursor-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
        properties.add("obs.audit.relay-enabled", () -> false);
        properties.add("management.tracing.enabled", () -> true);
        properties.add("management.tracing.sampling.probability", () -> 1.0);
        properties.add("management.logging.export.otlp.enabled", () -> true);
        properties.add("management.tracing.export.otlp.enabled", () -> true);
        properties.add("management.otlp.metrics.export.enabled", () -> true);
        String base = "http://127.0.0.1:" + COLLECTOR.getAddress().getPort();
        properties.add("management.opentelemetry.logging.export.otlp.endpoint", () -> base + "/v1/logs");
        properties.add("management.opentelemetry.tracing.export.otlp.endpoint", () -> base + "/v1/traces");
        properties.add("management.otlp.metrics.export.url", () -> base + "/v1/metrics");
    }

    @LocalServerPort int port;
    @Autowired Tracer tracer;
    @Autowired SdkLoggerProvider logging;
    @Autowired SdkTracerProvider tracing;
    @Autowired OtlpMeterRegistry metrics;

    public static class ResourceCleanup extends AbstractTestExecutionListener {
        @Override
        public int getOrder() {
            // afterTestClass callbacks run in reverse order; clean up after Spring closes the dirty context.
            return Ordered.HIGHEST_PRECEDENCE;
        }

        @Override
        public void afterTestClass(TestContext context) throws Exception {
            COLLECTOR.stop(0);
            DATABASE.stop();
            PKI.close();
        }
    }

    @Test
    void productionBootstrapCorrelatesAndExportsHttpLogsTracesAndMetrics() throws Exception {
        LoggerContext loggers = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger root = loggers.getLogger(Logger.ROOT_LOGGER_NAME);
        assertThat(root.getAppender("OTEL")).isInstanceOf(OpenTelemetryAppender.class);
        ConsoleAppender<ILoggingEvent> console = (ConsoleAppender<ILoggingEvent>) root.getAppender("CONSOLE");
        ListAppender<ILoggingEvent> capture = new ListAppender<>();
        capture.setContext(loggers);
        capture.start();
        Logger httpLog = loggers.getLogger("ua.obs.corporate.web.telemetry.HttpRequestLoggingFilter");
        httpLog.addAppender(capture);
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/web/v1/corporate/current"))
                    .header("traceparent", "00-" + TRACE + "-00f067aa0ba902b7-01").build();
            HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(response.headers().firstValue("X-Trace-Id")).contains(TRACE);
            assertThat(capture.list).hasSize(1);
            ILoggingEvent event = capture.list.getFirst();
            event.prepareForDeferredProcessing();
            assertThat(event.getMDCPropertyMap()).containsEntry("traceId", TRACE);
            String span = event.getMDCPropertyMap().get("spanId");
            assertThat(span).matches("[0-9a-f]{16}").isNotEqualTo("00f067aa0ba902b7");
            JsonNode json = JsonMapper.builder().build().readTree(console.getEncoder().encode(event));
            assertThat(json.get("traceId").asText()).isEqualTo(TRACE);
            assertThat(json.get("spanId").asText()).isEqualTo(span);
            assertThat(json.get("service_name").asText()).isEqualTo("obs-corporate-service");
            logging.forceFlush().join(5, TimeUnit.SECONDS);
            tracing.forceFlush().join(5, TimeUnit.SECONDS);
            assertThat(exportedCompletionSpan()).isEqualTo(span);
            assertThat(SIGNALS.get("traces").poll(5, TimeUnit.SECONDS)).isNotEmpty();
            metrics.counter("corporate.telemetry.bootstrap.checked").increment();
            ReflectionTestUtils.invokeMethod(metrics, "publish");
            assertThat(SIGNALS.get("metrics").poll(5, TimeUnit.SECONDS)).isNotEmpty();
            assertThat(tracer.currentSpan()).isNull();
        } finally {
            httpLog.detachAppender(capture);
            capture.stop();
        }
    }

    private static String exportedCompletionSpan() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            byte[] batch = SIGNALS.get("logs").poll(100, TimeUnit.MILLISECONDS);
            if (batch == null) continue;
            for (byte[] resource : fields(batch, 1)) {
                for (byte[] scope : fields(resource, 2)) {
                    for (byte[] record : fields(scope, 2)) {
                        List<byte[]> bodies = fields(record, 5);
                        if (bodies.isEmpty()) continue;
                        List<byte[]> text = fields(bodies.getFirst(), 1);
                        if (text.isEmpty() || !new String(text.getFirst(), StandardCharsets.UTF_8).equals("HTTP request completed")) continue;
                        if (!HexFormat.of().formatHex(fields(record, 9).getFirst()).equals(TRACE)) continue;
                        return HexFormat.of().formatHex(fields(record, 10).getFirst());
                    }
                }
            }
        }
        throw new AssertionError("Production OTLP appender did not export the correlated completion event");
    }
}
