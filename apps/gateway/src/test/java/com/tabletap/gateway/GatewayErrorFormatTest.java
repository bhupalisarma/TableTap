package com.tabletap.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import com.tabletap.common.error.ApiError;
import com.tabletap.common.error.ErrorCodes;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The gateway writes its own errors (it does not use the servlet-based common module at runtime), so this
 * proves them identical to the services' format, using common's {@link ApiError} and {@link ErrorCodes}
 * themselves: same fields in the same order and nothing else, a code common knows, the same trace ID form,
 * and the trace ID in the same header.
 */
class GatewayErrorFormatTest {

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    /** The form of common's TraceIdFilter IDs: 16 random bytes in lowercase hex. */
    private static final String TRACE_ID = "[0-9a-f]{32}";
    private static final String TRACE_HEADER = "X-Trace-Id";

    @Test
    void aWrittenErrorIsExactlyCommonsApiError() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/x"));

        ErrorResponses.write(exchange, HttpStatus.NOT_FOUND, "NOT_FOUND", "No such endpoint").block();

        assertMatchesCommonFormat(exchange.getResponse().getStatusCode().value(),
                exchange.getResponse().getHeaders(), exchange.getResponse().getBodyAsString().block(), 404, "NOT_FOUND");
    }

    @Test
    void codesForAStatusAreCommonsCodes() {
        IntStream.rangeClosed(400, 599).forEach(status -> assertThat(ErrorResponses.codeFor(status))
                .as("status %d", status).isEqualTo(ErrorCodes.forStatus(status)));
    }

    @Test
    void everyCodeTheGatewayWritesIsDefinedInCommon() {
        Set<String> gatewayCodes = Stream.concat(
                        Stream.of("NOT_FOUND", "UNAUTHENTICATED", "RATE_LIMITED", "SERVICE_UNAVAILABLE", "INTERNAL_ERROR"),
                        IntStream.rangeClosed(400, 599).mapToObj(ErrorResponses::codeFor))
                .collect(Collectors.toSet());

        assertThat(commonCodes()).containsAll(gatewayCodes);
    }

    /**
     * Checks a gateway error response against common's format. Used here and by the tests that call the
     * running gateway.
     */
    static void assertMatchesCommonFormat(int status, HttpHeaders headers, String body, int expectedStatus,
            String expectedCode) {
        assertThat(status).isEqualTo(expectedStatus);
        assertThat(headers.getContentType()).isNotNull();
        assertThat(headers.getContentType().toString()).startsWith("application/json");

        // Parses as common's ApiError with no unknown field, and reads back to exactly the same JSON
        // (same fields, same order, no null "details"), as the services' ApiErrorWriter would write it.
        ApiError error = JSON.readValue(body, ApiError.class);
        JsonNode written = JSON.readTree(body);
        JsonNode canonical = JSON.valueToTree(error);
        assertThat(written).isEqualTo(canonical);
        assertThat(fieldNames(written)).isEqualTo(fieldNames(canonical)).containsExactly("error", "message", "traceId");

        assertThat(error.error()).isEqualTo(expectedCode).isIn(commonCodes());
        assertThat(error.message()).isNotBlank();
        assertThat(error.traceId()).matches(TRACE_ID);
        assertThat(headers.getFirst(TRACE_HEADER)).isEqualTo(error.traceId());
    }

    static void assertMatchesCommonFormat(java.net.http.HttpResponse<String> response, int expectedStatus,
            String expectedCode) {
        HttpHeaders headers = new HttpHeaders();
        response.headers().map().forEach(headers::addAll);
        assertMatchesCommonFormat(response.statusCode(), headers, response.body(), expectedStatus, expectedCode);
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.propertyNames().forEach(names::add);
        return names;
    }

    private static Set<String> commonCodes() {
        return Stream.of(ErrorCodes.class.getDeclaredFields())
                .filter(f -> Modifier.isStatic(f.getModifiers()) && f.getType() == String.class)
                .map(GatewayErrorFormatTest::value)
                .collect(Collectors.toSet());
    }

    private static String value(Field field) {
        try {
            return (String) field.get(null);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }
}
