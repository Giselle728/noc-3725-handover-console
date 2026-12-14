package com.noc.handover.controller;

import com.noc.handover.model.ApiResponse;
import com.noc.handover.model.SleepingCellDetectionResult;
import com.noc.handover.model.SleepingCellSummary;
import com.noc.handover.model.SleepingCellSuspect;
import com.noc.handover.service.SleepingCellService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * REST endpoints for running sleeping-cell detection and querying persisted suspects.
 */
@RestController
@RequestMapping("/api/sleeping-cells")
public class SleepingCellController {

    private final SleepingCellService sleepingCellService;

    public SleepingCellController(SleepingCellService sleepingCellService) {
        this.sleepingCellService = sleepingCellService;
    }

    @PostMapping("/detect")
    public ApiResponse<SleepingCellDetectionResult> detect() {
        return ApiResponse.ok(sleepingCellService.detectSleepingCells());
    }

    @GetMapping
    public ApiResponse<List<SleepingCellSuspect>> listSuspects(
            @RequestParam(name = "cluster", required = false) String cluster,
            @RequestParam(name = "site", required = false) String site,
            @RequestParam(name = "vendor", required = false) String vendor
    ) {
        return ApiResponse.ok(sleepingCellService.getSuspects(cluster, site, vendor));
    }

    @GetMapping("/summary")
    public ApiResponse<SleepingCellSummary> summary(
            @RequestParam(name = "cluster", required = false) String cluster,
            @RequestParam(name = "site", required = false) String site,
            @RequestParam(name = "vendor", required = false) String vendor
    ) {
        return ApiResponse.ok(sleepingCellService.getSummary(cluster, site, vendor));
    }
}
