package com.noc.handover.model;

/**
 * Execution state of the CSV ingestion pipeline.
 */
public enum PipelineState {
    IDLE,
    RUNNING,
    COMPLETED,
    FAILED
}
