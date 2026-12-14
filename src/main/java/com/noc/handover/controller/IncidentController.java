package com.noc.handover.controller;

import com.noc.handover.model.ApiResponse;
import com.noc.handover.model.IncidentDetectionResult;
import com.noc.handover.model.IncidentSummary;
import com.noc.handover.model.SiteIncident;
import com.noc.handover.service.IncidentService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * REST endpoints for running incident detection and querying persisted site-level incidents.
 */
@RestController
@RequestMapping("/api/incidents")
public class IncidentController {

    private final IncidentService incidentService;

    public IncidentController(IncidentService incidentService) {
        this.incidentService = incidentService;
    }

    @PostMapping("/detect")
    public ApiResponse<IncidentDetectionResult> detectIncidents() {
        return ApiResponse.ok(incidentService.detectIncidents());
    }

    @GetMapping
    public ApiResponse<List<SiteIncident>> listIncidents(
            @RequestParam(name = "cluster", required = false) String cluster,
            @RequestParam(name = "site", required = false) String site,
            @RequestParam(name = "vendor", required = false) String vendor,
            @RequestParam(name = "classification", required = false) String classification
    ) {
        return ApiResponse.ok(incidentService.getIncidents(cluster, site, vendor, classification));
    }

    @GetMapping("/summary")
    public ApiResponse<IncidentSummary> summary(
            @RequestParam(name = "cluster", required = false) String cluster,
            @RequestParam(name = "site", required = false) String site,
            @RequestParam(name = "vendor", required = false) String vendor,
            @RequestParam(name = "classification", required = false) String classification
    ) {
        return ApiResponse.ok(incidentService.getSummary(cluster, site, vendor, classification));
    }
}
