package com.noc.handover.controller;

import com.noc.handover.model.ApiResponse;
import com.noc.handover.model.PipelineStatus;
import com.noc.handover.service.CsvIngestionService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints to trigger and inspect the NOC-3725 CSV ingestion pipeline.
 */
@RestController
@RequestMapping("/api/pipeline")
public class PipelineController {

    private final CsvIngestionService csvIngestionService;

    public PipelineController(CsvIngestionService csvIngestionService) {
        this.csvIngestionService = csvIngestionService;
    }

    @PostMapping("/run")
    public ApiResponse<PipelineStatus> runPipeline(
            @RequestParam(name = "workers", defaultValue = "4") int workers
    ) {
        return ApiResponse.ok(csvIngestionService.runPipeline(workers));
    }

    @GetMapping("/status")
    public ApiResponse<PipelineStatus> status() {
        return ApiResponse.ok(csvIngestionService.getStatus());
    }
}
