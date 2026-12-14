package com.noc.handover.model;

import java.time.LocalDateTime;

/**
 * Maintenance window row parsed from maintenance.csv.
 */
public record MaintenanceRecord(
        String ticket,
        String siteId,
        String activity,
        LocalDateTime startIst,
        LocalDateTime endIst
) {
}
