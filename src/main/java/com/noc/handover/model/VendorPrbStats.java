package com.noc.handover.model;

/**
 * Per-vendor PRB utilization distribution and scale diagnostics.
 */
public record VendorPrbStats(
        String vendor,
        long nonNullCount,
        long nullCount,
        Double rawMin,
        Double rawMax,
        Double rawP50,
        Double rawP95,
        Double normalizedMean,
        String scale
) {
}
