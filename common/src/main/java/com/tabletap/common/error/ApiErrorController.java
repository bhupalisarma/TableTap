package com.tabletap.common.error;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.common.web.TraceIds;

/**
 * Replaces Spring Boot's default {@code /error} page so that errors raised outside controllers (in
 * filters, or by the servlet container) still use the {@link ApiError} format.
 */
@RestController
public class ApiErrorController implements ErrorController {

    @RequestMapping("${server.error.path:/error}")
    ResponseEntity<ApiError> error(HttpServletRequest request) {
        Object raw = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int status = raw instanceof Integer code ? code : HttpStatus.INTERNAL_SERVER_ERROR.value();
        HttpStatus resolved = HttpStatus.resolve(status);
        String message = status >= 500 || resolved == null ? "An unexpected error occurred" : resolved.getReasonPhrase();
        return ResponseEntity.status(status).body(new ApiError(ErrorCodes.forStatus(status), message, TraceIds.current()));
    }
}
