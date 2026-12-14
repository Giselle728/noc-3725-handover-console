package com.noc.handover.service;

/**
 * Thrown when a pipeline run is requested while another run is already active (HTTP 409).
 */
public class PipelineConflictException extends RuntimeException {

    public PipelineConflictException(String message) {
        super(message);
    }
}
