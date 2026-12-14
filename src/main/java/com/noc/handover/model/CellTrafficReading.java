package com.noc.handover.model;

import java.time.Instant;

/**
 * Clean KPI traffic reading joined with cell inventory metadata.
 */
public record CellTrafficReading(
        String cellId,
        String siteId,
        String cluster,
        String vendor,
        String status,
        Instant ts,
        long dlBytesDelta,
        Integer availSec,
        Integer rrcConn,
        Integer callAttempts
) {
}
