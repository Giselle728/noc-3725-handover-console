package com.noc.handover.model;

import java.util.List;

/**
 * Aggregated clean KPI analytics returned by /api/analytics/summary.
 */
public record AnalyticsSummary(
        long cleanReadings,
        double totalTrafficGb,
        Double meanPrbPercent,
        List<VendorPrbStats> vendorPrbStats
) {
}
