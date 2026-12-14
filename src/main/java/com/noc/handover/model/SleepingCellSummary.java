package com.noc.handover.model;

import java.util.Map;

/**
 * Aggregated summary of persisted sleeping-cell suspects.
 */
public record SleepingCellSummary(
        long totalSuspects,
        long highConfidenceCount,
        long mediumConfidenceCount,
        Double avgTrafficChangePercent,
        long totalBusyZeroIntervals,
        Map<String, Long> vendorBreakdown
) {
}
