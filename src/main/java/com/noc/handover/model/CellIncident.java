package com.noc.handover.model;

import java.time.Instant;

/**
 * Cell-level outage incident representing >= 2 consecutive 5-minute down intervals (avail_sec = 0).
 */
public record CellIncident(
        String incidentId,
        String cellId,
        String siteId,
        String cluster,
        String vendor,
        Instant startTimestamp,
        Instant endTimestamp,
        long durationMinutes,
        int downIntervalCount
) {
}
