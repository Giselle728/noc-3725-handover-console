package com.noc.handover.model;

import java.util.List;

/**
 * Summary returned by POST /api/pipeline/ingest-late after streaming kpi_late.csv,
 * applying R1 deduplication against kpi_clean, recalculating affected traffic deltas,
 * and refreshing incidents and sleeping-cell detection.
 */
public record LateIngestionResult(
        String file,
        long rawRowsRead,
        long insertedCount,
        long replacedCount,
        long ignoredCount,
        int affectedCellCount,
        List<String> affectedCells,
        long durationMs,
        long cleanReadings,
        double totalTrafficGb,
        Double meanPrbPercent,
        long totalCellIncidents,
        long totalSiteIncidents,
        long unplannedIncidents,
        long sleepingCellSuspects
) {
}
