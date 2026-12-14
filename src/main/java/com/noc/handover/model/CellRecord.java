package com.noc.handover.model;

import java.time.OffsetDateTime;

/**
 * Cell inventory row parsed from cells.csv.
 */
public record CellRecord(
        String cellId,
        String siteId,
        String cluster,
        String vendor,
        int bandMhz,
        String status,
        OffsetDateTime decommissionedAt
) {
}
