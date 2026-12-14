package com.noc.handover.model;

/**
 * Expected CSV input datasets for the NOC-3725 handover pipeline.
 */
public record DatasetSpec(
        String filename,
        String description,
        String ingestionStatus
) {
}
