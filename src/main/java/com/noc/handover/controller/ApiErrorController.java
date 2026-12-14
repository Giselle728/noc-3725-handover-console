package com.noc.handover.controller;

import com.noc.handover.model.ApiResponse;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Fallback /error handler ensuring container-dispatched JSON error responses
 * also include "handover_ref": "NOC-3725".
 */
@RestController
public class ApiErrorController implements ErrorController {

    @RequestMapping(value = "${server.error.path:${error.path:/error}}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Void>> handleError(HttpServletRequest request) {
        Object statusAttr = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int statusCode = statusAttr instanceof Integer code ? code : HttpStatus.INTERNAL_SERVER_ERROR.value();
        HttpStatus status = HttpStatus.resolve(statusCode);
        HttpStatus effectiveStatus = status != null ? status : HttpStatus.INTERNAL_SERVER_ERROR;

        Object messageAttr = request.getAttribute(RequestDispatcher.ERROR_MESSAGE);
        String message = (messageAttr instanceof String msg && !msg.isBlank())
                ? msg
                : effectiveStatus.getReasonPhrase();

        Object uriAttr = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        String path = uriAttr instanceof String uri ? uri : request.getRequestURI();

        return ResponseEntity.status(effectiveStatus)
                .body(ApiResponse.error(effectiveStatus.name(), message, path));
    }
}
