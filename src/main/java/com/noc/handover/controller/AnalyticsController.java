package com.noc.handover.controller;

import com.noc.handover.model.AnalyticsSummary;
import com.noc.handover.model.ApiResponse;
import com.noc.handover.service.AnalyticsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoint exposing clean KPI analytics summaries.
 */
@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    public AnalyticsController(AnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    @GetMapping("/summary")
    public ApiResponse<AnalyticsSummary> summary() {
        return ApiResponse.ok(analyticsService.getSummary());
    }
}
