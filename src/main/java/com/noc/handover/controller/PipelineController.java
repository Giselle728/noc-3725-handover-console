package com.noc.handover.controller;

import com.noc.handover.model.AnalyticsSummary;
import com.noc.handover.model.ApiResponse;
import com.noc.handover.model.IncidentDetectionResult;
import com.noc.handover.model.LateIngestionResult;
import com.noc.handover.model.PipelineStatus;
import com.noc.handover.model.SleepingCellDetectionResult;
import com.noc.handover.service.AnalyticsService;
import com.noc.handover.service.CsvIngestionService;
import com.noc.handover.service.IncidentService;
import com.noc.handover.service.SleepingCellService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints to trigger and inspect the NOC-3725 CSV ingestion pipeline,
 * including incremental late-arriving KPI ingestion.
 */
@RestController
@RequestMapping("/api/pipeline")
public class PipelineController {

    private final CsvIngestionService csvIngestionService;
    private final AnalyticsService analyticsService;
    private final IncidentService incidentService;
    private final SleepingCellService sleepingCellService;

    public PipelineController(
            CsvIngestionService csvIngestionService,
            AnalyticsService analyticsService,
            IncidentService incidentService,
            SleepingCellService sleepingCellService
    ) {
        this.csvIngestionService = csvIngestionService;
        this.analyticsService = analyticsService;
        this.incidentService = incidentService;
        this.sleepingCellService = sleepingCellService;
    }

    @PostMapping("/run")
    public ApiResponse<PipelineStatus> runPipeline(
            @RequestParam(name = "workers", defaultValue = "4") int workers
    ) {
        return ApiResponse.ok(csvIngestionService.runPipeline(workers));
    }

    @PostMapping("/ingest-late")
    public ApiResponse<LateIngestionResult> ingestLate() {
        CsvIngestionService.LateIngestionExecution exec = csvIngestionService.ingestLateKpi();
        AnalyticsSummary summary = analyticsService.getSummary();
        IncidentDetectionResult incidentResult = incidentService.detectIncidents();
        SleepingCellDetectionResult sleepingResult = sleepingCellService.detectSleepingCells();

        return ApiResponse.ok(new LateIngestionResult(
                exec.file(),
                exec.rawRowsRead(),
                exec.insertedCount(),
                exec.replacedCount(),
                exec.ignoredCount(),
                exec.affectedCells().size(),
                exec.affectedCells(),
                exec.durationMs(),
                summary.cleanReadings(),
                summary.totalTrafficGb(),
                summary.meanPrbPercent(),
                incidentResult.totalCellIncidents(),
                incidentResult.totalSiteIncidents(),
                incidentResult.unplannedIncidents(),
                sleepingResult.suspectCount()
        ));
    }

    @GetMapping("/status")
    public ApiResponse<PipelineStatus> status() {
        return ApiResponse.ok(csvIngestionService.getStatus());
    }
}
