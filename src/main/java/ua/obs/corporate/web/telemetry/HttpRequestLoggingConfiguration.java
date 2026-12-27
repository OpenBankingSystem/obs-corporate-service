package ua.obs.corporate.web.telemetry;

import io.micrometer.common.KeyValues;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.micrometer.observation.autoconfigure.ObservationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.server.observation.DefaultServerRequestObservationConvention;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.http.server.observation.ServerRequestObservationConvention;

@Configuration(proxyBeanMethods = false)
public class HttpRequestLoggingConfiguration {
    @Bean
    ServerRequestObservationConvention httpRequestObservationConvention(ObservationProperties properties) {
        return new DefaultServerRequestObservationConvention(properties.getHttp().getServer().getRequests().getName()) {
            @Override
            public KeyValues getHighCardinalityKeyValues(ServerRequestObservationContext context) {
                // Spring's default http.url contains opaque references from the raw request URI.
                // Keep the standard method/status/route metrics and span tags, without that URL.
                return KeyValues.empty();
            }
        };
    }

    @Bean
    FilterRegistrationBean<HttpRequestLoggingFilter> httpRequestLoggingFilter(ObjectProvider<Tracer> tracers) {
        FilterRegistrationBean<HttpRequestLoggingFilter> registration =
                new FilterRegistrationBean<>(new HttpRequestLoggingFilter(tracers.getIfAvailable()));
        // Boot's ServerHttpObservationFilter opens the server span at HIGHEST_PRECEDENCE + 1.
        // Run inside that scope and before Spring Security, including requests refused by authentication.
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 2);
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.setAsyncSupported(true);
        return registration;
    }
}
