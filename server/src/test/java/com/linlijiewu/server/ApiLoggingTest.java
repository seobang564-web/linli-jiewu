package com.linlijiewu.server;

import static org.assertj.core.api.Assertions.assertThat;

import com.linlijiewu.server.common.ApiRequestLogFilter;
import com.linlijiewu.server.common.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

@ExtendWith(OutputCaptureExtension.class)
class ApiLoggingTest {
    @Test
    void logsRouteAndStatusWithoutRequestValues(CapturedOutput output) throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/conversations/123456789/messages");
        request.addHeader("Authorization", "Bearer private-token");
        request.setQueryString("token=private-query");
        request.setContent("private-message".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/conversations/{id}/messages");
        var response = new MockHttpServletResponse();
        new ApiRequestLogFilter().doFilter(request, response, (req, res) -> response.setStatus(403));
        assertThat(output.getAll()).contains("route=/api/conversations/{id}/messages status=403 durationMs=")
                .doesNotContain("123456789", "private-token", "private-query", "private-message");
    }

    @Test
    void logsErrorTypesWithoutExceptionText(CapturedOutput output) {
        var error = new IllegalStateException("private-sql", new IllegalArgumentException("private-value"));
        assertThat(new GlobalExceptionHandler().handleUnexpected(error).getStatusCode().value()).isEqualTo(500);
        assertThat(output.getAll()).contains("type=IllegalStateException cause=IllegalArgumentException")
                .doesNotContain("private-sql", "private-value");
    }
}
