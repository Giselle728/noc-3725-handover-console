package com.noc.handover.model;

/**
 * Summary counts for persisted incidents.
 */
public record IncidentSummary(
        long totalIncidents,
        long plannedIncidents,
        long unplannedIncidents,
        long totalCellIncidents
) {
}
