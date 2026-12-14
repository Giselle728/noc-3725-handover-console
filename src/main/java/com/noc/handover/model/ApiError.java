package com.noc.handover.model;

/**
 * Structured error details included in failed API responses.
 */
public record ApiError(
        String code,
        String message,
        String path
) {
}
