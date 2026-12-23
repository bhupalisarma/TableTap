package com.tabletap.common.error;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.common.web.TraceIds;

class GlobalExceptionHandlerTest {

    record Body(@NotBlank String name, @Positive int quantity) {
    }

    @RestController
    static class FailingController {

        @GetMapping("/api-exception")
        void apiException() {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_TRANSITION", "Order cannot move from SERVED to PLACED");
        }

        @GetMapping("/api-exception-details")
        void apiExceptionWithDetails() {
            throw new ApiException(HttpStatus.CONFLICT, "SPLIT_CHANGED", "Changed meanwhile",
                    java.util.Map.of("version", 3));
        }

        @GetMapping("/unexpected")
        void unexpected() {
            throw new IllegalStateException("connection to db-internal-host:5432 refused");
        }

        @GetMapping("/denied")
        void denied() {
            throw new AccessDeniedException("no");
        }

        @GetMapping("/param")
        void param(@RequestParam int page) {
        }

        @PostMapping("/validate")
        void validate(@Valid @RequestBody Body body) {
        }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new FailingController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        MDC.put(TraceIds.MDC_KEY, "trace-123");
    }

    @AfterEach
    void tearDown() {
        MDC.remove(TraceIds.MDC_KEY);
    }

    @Test
    void apiExceptionKeepsItsStatusCodeAndMessage() throws Exception {
        mvc.perform(get("/api-exception"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_TRANSITION"))
                .andExpect(jsonPath("$.message").value("Order cannot move from SERVED to PLACED"))
                .andExpect(jsonPath("$.traceId").value("trace-123"))
                .andExpect(jsonPath("$.details").doesNotExist());
    }

    @Test
    void detailsAreAddedOnlyWhenGiven() throws Exception {
        mvc.perform(get("/api-exception-details"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("SPLIT_CHANGED"))
                .andExpect(jsonPath("$.details.version").value(3));
    }

    @Test
    void unexpectedErrorsDoNotLeakInternals() throws Exception {
        mvc.perform(get("/unexpected"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value("An unexpected error occurred"));
    }

    @Test
    void accessDeniedStaysForbidden() throws Exception {
        mvc.perform(get("/denied"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));
    }

    @Test
    void invalidBodyListsEveryFieldError() throws Exception {
        mvc.perform(post("/validate").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\",\"quantity\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("name:")))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("quantity:")));
    }

    @Test
    void malformedJsonIsReportedWithoutParserDetails() throws Exception {
        mvc.perform(post("/validate").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_REQUEST"))
                .andExpect(jsonPath("$.message").value("Request body is missing or malformed"));
    }

    @Test
    void missingAndMistypedParameters() throws Exception {
        mvc.perform(get("/param"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Missing parameter: page"));
        mvc.perform(get("/param").param("page", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for parameter: page"));
    }

    @Test
    void wrongMethod() throws Exception {
        mvc.perform(post("/denied"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error").value("METHOD_NOT_ALLOWED"));
    }
}
