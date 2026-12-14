package com.noc.handover.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * Pipeline execution metrics and status returned by /api/pipeline/run and /api/pipeline/status.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PipelineStatus(
        PipelineState state,
        int workers,
        long rawRows,
        long cleanReadings,
        long durationMs,
        double rowsPerSecond,
        Instant startedAt,
        Instant completedAt,
        String errorMessage
) {
}
