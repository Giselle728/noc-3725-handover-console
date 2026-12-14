package com.noc.handover.service;

import com.noc.handover.model.AnalyticsSummary;
import com.noc.handover.repository.AnalyticsRepository;
import org.springframework.stereotype.Service;

/**
 * Provides aggregated analytics over ingested clean KPI readings.
 */
@Service
public class AnalyticsService {

    private final AnalyticsRepository analyticsRepository;

    public AnalyticsService(AnalyticsRepository analyticsRepository) {
        this.analyticsRepository = analyticsRepository;
    }

    public AnalyticsSummary getSummary() {
        return analyticsRepository.getSummary();
    }
}
