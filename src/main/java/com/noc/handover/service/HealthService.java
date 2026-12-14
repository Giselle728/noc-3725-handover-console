package com.noc.handover.service;

import com.noc.handover.model.DatasetSpec;
import com.noc.handover.model.HealthStatus;
import com.noc.handover.repository.HealthRepository;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Provides application and H2 database health information for the NOC-3725 shell.
 */
@Service
public class HealthService {

    private final HealthRepository healthRepository;

    public HealthService(HealthRepository healthRepository) {
        this.healthRepository = healthRepository;
    }

    public HealthStatus getHealthStatus() {
        boolean dbUp = healthRepository.isDatabaseReachable();
        String dbStatus = dbUp ? "UP" : "DOWN";
        String appStatus = dbUp ? "UP" : "DEGRADED";

        List<DatasetSpec> expectedDatasets = List.of(
                new DatasetSpec("kpi_5min.csv", "5-minute RAN/cell KPI telemetry", "NOT_LOADED"),
                new DatasetSpec("cells.csv", "Cell site inventory and topology metadata", "NOT_LOADED"),
                new DatasetSpec("maintenance.csv", "Scheduled and active maintenance windows", "NOT_LOADED")
        );

        return new HealthStatus("NOC-3725", appStatus, dbStatus, expectedDatasets);
    }
}
