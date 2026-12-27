package ua.obs.corporate.web.telemetry;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/** Technical completion logs use the framework's server span and never read request data. */
final class HttpRequestLoggingFilter extends OncePerRequestFilter {
    private static final Logger LOG = LoggerFactory.getLogger(HttpRequestLoggingFilter.class);
    private final @Nullable Tracer tracer;

    HttpRequestLoggingFilter(@Nullable Tracer tracer) {
        this.tracer = tracer;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long started = System.nanoTime();
        Span span = tracer == null ? null : tracer.currentSpan();
        if (span != null) response.setHeader("X-Trace-Id", span.context().traceId());
        boolean returned = false;
        try {
            chain.doFilter(request, response);
            returned = true;
        } finally {
            if (request.isAsyncStarted()) {
                request.getAsyncContext().addListener(new CompletionListener(request, response, started, span));
            } else {
                completion(request, returned ? response.getStatus() : 500, started);
            }
        }
    }

    private static void completion(HttpServletRequest request, int status, long started) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String route = pattern == null ? "UNMATCHED" : pattern.toString();
        LOG.atInfo()
                .addKeyValue("event", "http.server.request.completed")
                .addKeyValue("http.request.method", request.getMethod())
                .addKeyValue("http.route", route)
                .addKeyValue("http.response.status_code", status)
                .addKeyValue("duration_ms", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started))
                .log("HTTP request completed");
    }

    private final class CompletionListener implements AsyncListener {
        private final HttpServletRequest request;
        private final HttpServletResponse response;
        private final long started;
        private final @Nullable Span span;

        CompletionListener(HttpServletRequest request, HttpServletResponse response, long started, @Nullable Span span) {
            this.request = request;
            this.response = response;
            this.started = started;
            this.span = span;
        }

        @Override
        public void onComplete(AsyncEvent event) {
            if (tracer == null || span == null) {
                completion(request, response.getStatus(), started);
                return;
            }
            try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
                completion(request, response.getStatus(), started);
            }
        }

        @Override
        public void onStartAsync(AsyncEvent event) {
            event.getAsyncContext().addListener(this);
        }

        @Override
        public void onTimeout(AsyncEvent event) { }

        @Override
        public void onError(AsyncEvent event) { }
    }
}
