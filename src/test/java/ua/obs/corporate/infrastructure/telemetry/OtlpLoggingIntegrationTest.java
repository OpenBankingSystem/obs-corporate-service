package ua.obs.corporate.infrastructure.telemetry;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.OutputStreamAppender;
import com.google.protobuf.CodedInputStream;
import com.google.protobuf.WireFormat;
import com.sun.net.httpserver.HttpServer;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Scope;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.logging.logback.StructuredLogEncoder;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.logging.OpenTelemetryLoggingAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.logging.otlp.OtlpLoggingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Checks the real Logback bridge and Boot's OTLP exporter against a loopback collector. */
class OtlpLoggingIntegrationTest {
    private static final String TRACE = "0123456789abcdef0123456789abcdef";
    private static final String SPAN = "0123456789abcdef";

    @Test
    void theSameEventIsJsonOnStdoutAndAnOtlpLogWithItsTraceAndSpan() throws Exception {
        BlockingQueue<byte[]> requests = new LinkedBlockingQueue<>();
        HttpServer collector = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        collector.createContext("/v1/logs", exchange -> {
            assertThat(exchange.getRequestMethod()).isEqualTo("POST");
            assertThat(exchange.getRequestHeaders().getFirst("Content-Type")).isEqualTo("application/x-protobuf");
            requests.add(exchange.getRequestBody().readAllBytes());
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().close();
            exchange.close();
        });
        collector.start();
        try {
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(OpenTelemetrySdkAutoConfiguration.class,
                            OpenTelemetryLoggingAutoConfiguration.class, OtlpLoggingAutoConfiguration.class))
                    .withPropertyValues("management.logging.export.otlp.enabled=true",
                            "management.opentelemetry.logging.export.otlp.endpoint=http://127.0.0.1:"
                                    + collector.getAddress().getPort() + "/v1/logs",
                            "management.opentelemetry.logging.export.otlp.transport=http",
                            "management.opentelemetry.resource-attributes[service.name]=obs-corporate-service")
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        OpenTelemetry telemetry = context.getBean(OpenTelemetry.class);
                        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
                        LoggerContext loggers = new LoggerContext();
                        loggers.putObject(org.springframework.core.env.Environment.class.getName(), context.getEnvironment());
                        // A separate logger context avoids changing other tests' root appenders or SDK installation.
                        loggers.setMDCAdapter(((LoggerContext) org.slf4j.LoggerFactory.getILoggerFactory()).getMDCAdapter());
                        StructuredLogEncoder encoder = new StructuredLogEncoder();
                        encoder.setContext(loggers);
                        encoder.setFormat("logstash");
                        encoder.start();
                        OutputStreamAppender<ILoggingEvent> console = new OutputStreamAppender<>();
                        console.setContext(loggers);
                        console.setEncoder(encoder);
                        console.setOutputStream(stdout);
                        console.start();
                        OpenTelemetryAppender otlp = new OpenTelemetryAppender();
                        otlp.setContext(loggers);
                        otlp.setCaptureKeyValuePairAttributes(true);
                        otlp.setCaptureMdcAttributes("traceId,spanId");
                        otlp.setOpenTelemetry(telemetry);
                        otlp.start();
                        Logger logger = loggers.getLogger("corporate.telemetry.test");
                        logger.setAdditive(false);
                        logger.addAppender(console);
                        logger.addAppender(otlp);
                        Span span = Span.wrap(SpanContext.create(TRACE, SPAN, TraceFlags.getSampled(), TraceState.getDefault()));
                        try (Scope ignored = span.makeCurrent(); MDC.MDCCloseable traceId = MDC.putCloseable("traceId", TRACE);
                                MDC.MDCCloseable spanId = MDC.putCloseable("spanId", SPAN)) {
                            logger.atInfo().addKeyValue("event", "telemetry.export.checked")
                                    .addKeyValue("http.response.status_code", 200).log("Telemetry export checked");
                        }
                        context.getBean(SdkLoggerProvider.class).forceFlush().join(5, TimeUnit.SECONDS);
                        byte[] wire = requests.poll(5, TimeUnit.SECONDS);
                        assertThat(wire).isNotNull();
                        // Decode only the standard resource/scope/log nesting and correlation fields.
                        byte[] resource = fields(wire, 1).getFirst();
                        byte[] scope = fields(resource, 2).getFirst();
                        byte[] record = fields(scope, 2).getFirst();
                        assertThat(HexFormat.of().formatHex(fields(record, 9).getFirst())).isEqualTo(TRACE);
                        assertThat(HexFormat.of().formatHex(fields(record, 10).getFirst())).isEqualTo(SPAN);
                        byte[] body = fields(record, 5).getFirst();
                        assertThat(new String(fields(body, 1).getFirst(), StandardCharsets.UTF_8)).isEqualTo("Telemetry export checked");
                        assertThat(new String(wire, StandardCharsets.ISO_8859_1)).contains("obs-corporate-service", "telemetry.export.checked");
                        JsonNode json = JsonMapper.builder().build().readTree(stdout.toString(StandardCharsets.UTF_8));
                        assertThat(json.get("traceId").asText()).isEqualTo(TRACE);
                        assertThat(json.get("spanId").asText()).isEqualTo(SPAN);
                        assertThat(json.get("event").asText()).isEqualTo("telemetry.export.checked");
                        assertThat(json.get("http.response.status_code").asInt()).isEqualTo(200);
                        assertThat(MDC.get("traceId")).isNull();
                        assertThat(MDC.get("spanId")).isNull();
                        loggers.stop();
                    });
        } finally {
            collector.stop(0);
        }
    }

    static List<byte[]> fields(byte[] message, int number) throws IOException {
        CodedInputStream input = CodedInputStream.newInstance(message);
        List<byte[]> values = new ArrayList<>();
        int tag;
        while ((tag = input.readTag()) != 0) {
            if (WireFormat.getTagFieldNumber(tag) == number && WireFormat.getTagWireType(tag) == WireFormat.WIRETYPE_LENGTH_DELIMITED)
                values.add(input.readByteArray());
            else input.skipField(tag);
        }
        return values;
    }
}
