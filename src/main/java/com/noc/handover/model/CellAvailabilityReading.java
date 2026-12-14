package com.noc.handover.model;

import java.time.Instant;

/**
 * Lightweight projection of clean KPI availability readings ordered per cell.
 */
public record CellAvailabilityReading(
        String cellId,
        String siteId,
        String cluster,
        String vendor,
        Instant ts,
        Integer availSec
) {
}
