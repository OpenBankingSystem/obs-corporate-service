package ua.obs.corporate.web.telemetry;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.io.IOException;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpRequestLoggingFilterTest {
    private final Logger logger = (Logger) LoggerFactory.getLogger(HttpRequestLoggingFilter.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final HttpRequestLoggingFilter filter = new HttpRequestLoggingFilter(null);
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/clients/private-reference");
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @BeforeEach
    void captureLogs() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
        logs.stop();
    }

    @Test
    void tracingDisabledStillLogsCompletionWithoutPretendingToHaveTraceId() throws Exception {
        filter.doFilter(request, response, (req, res) -> response.setStatus(401));

        assertThat(response.getHeader("X-Trace-Id")).isNull();
        assertThat(fields()).containsEntry("http.response.status_code", 401).containsEntry("http.route", "UNMATCHED");
        assertThat(fields().toString()).doesNotContain("private-reference");
    }

    @Test
    void escapedServletFailureDoesNotLogAnIncorrectSuccessOrSensitiveException() {
        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
            throw new IOException("private-error");
        })).isInstanceOf(IOException.class);

        assertThat(fields()).containsEntry("http.response.status_code", 500);
        assertThat(logs.list.getFirst().getThrowableProxy()).isNull();
        assertThat(logs.list.getFirst().getFormattedMessage()).doesNotContain("private-error");
    }

    @Test
    void asynchronousRequestLogsFinalStatusAfterCompletion() throws Exception {
        request.setAsyncSupported(true);
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/clients/{reference}");
        filter.doFilter(request, response, (req, res) -> request.startAsync(req, res));
        assertThat(logs.list).isEmpty();

        response.setStatus(503);
        ((MockAsyncContext) request.getAsyncContext()).complete();

        assertThat(fields()).containsEntry("http.response.status_code", 503)
                .containsEntry("http.route", "/clients/{reference}");
    }

    private Map<String, Object> fields() {
        assertThat(logs.list).hasSize(1);
        return logs.list.getFirst().getKeyValuePairs().stream()
                .collect(Collectors.toMap(pair -> pair.key, pair -> pair.value));
    }
}
