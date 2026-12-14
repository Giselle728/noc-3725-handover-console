package com.noc.handover.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * Standard JSON envelope for all NOC-3725 API responses, including errors.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApiResponse<T> {

    public static final String HANDOVER_REF = "NOC-3725";

    @JsonProperty("handover_ref")
    private final String handoverRef = HANDOVER_REF;

    private final String status;
    private final Instant timestamp;
    private final T data;
    private final ApiError error;

    private ApiResponse(String status, T data, ApiError error) {
        this.status = status;
        this.timestamp = Instant.now();
        this.data = data;
        this.error = error;
    }

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>("OK", data, null);
    }

    public static <T> ApiResponse<T> error(String code, String message, String path) {
        return new ApiResponse<>("ERROR", null, new ApiError(code, message, path));
    }

    public String getHandoverRef() {
        return handoverRef;
    }

    public String getStatus() {
        return status;
    }

    public Instant getTimestamp() {
        return timestamp;
    }

    public T getData() {
        return data;
    }

    public ApiError getError() {
        return error;
    }
}
