package com.noc.handover.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/**
 * Merged site-level outage incident preserving affected cells, underlying cell-level incidents,
 * and PLANNED/UNPLANNED maintenance classification.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SiteIncident(
        String incidentId,
        String siteId,
        String cluster,
        String vendor,
        Instant startTimestamp,
        Instant endTimestamp,
        long durationMinutes,
        IncidentClassification classification,
        String maintenanceTicket,
        String maintenanceActivity,
        List<String> affectedCellIds,
        List<CellIncident> cellIncidents
) {
}
