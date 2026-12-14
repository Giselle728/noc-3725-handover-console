package com.noc.handover.model;

import java.util.List;

/**
 * Health check payload returned by /api/health.
 */
public record HealthStatus(
        String service,
        String applicationStatus,
        String databaseStatus,
        List<DatasetSpec> expectedDatasets
) {
}
