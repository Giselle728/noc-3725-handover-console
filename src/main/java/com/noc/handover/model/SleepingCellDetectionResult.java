package com.noc.handover.model;

import java.util.List;

/**
 * Result returned by POST /api/sleeping-cells/detect.
 */
public record SleepingCellDetectionResult(
        long cellsAnalyzed,
        long suspectCount,
        long highConfidenceCount,
        long mediumConfidenceCount,
        List<SleepingCellSuspect> suspects
) {
}
