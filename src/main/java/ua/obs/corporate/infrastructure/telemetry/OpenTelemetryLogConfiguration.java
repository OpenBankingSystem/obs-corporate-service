package ua.obs.corporate.infrastructure.telemetry;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Bridges the same SLF4J events sent to JSON stdout into the application's managed OTLP logging provider. */
@Configuration(proxyBeanMethods = false)
public class OpenTelemetryLogConfiguration {
    @Bean
    InitializingBean openTelemetryLogAppender(OpenTelemetry telemetry) {
        return () -> OpenTelemetryAppender.install(telemetry);
    }
}
