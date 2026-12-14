package com.noc.handover.model;

import java.util.List;

/**
 * Result returned by POST /api/incidents/detect.
 */
public record IncidentDetectionResult(
        long totalCellIncidents,
        long totalSiteIncidents,
        long plannedIncidents,
        long unplannedIncidents,
        List<SiteIncident> incidents
) {
}
