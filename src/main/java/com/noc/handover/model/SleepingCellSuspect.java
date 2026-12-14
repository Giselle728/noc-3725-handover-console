package com.noc.handover.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/**
 * Detected sleeping-cell suspect with Day 1 vs Day 2 baseline evidence,
 * individual consecutive streaks, and missing Day 2 interval count.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SleepingCellSuspect(
        String cellId,
        String siteId,
        String cluster,
        String vendor,
        double day1TrafficGb,
        double day2TrafficGb,
        double trafficChangePercent,
        double day1AvgMbPerInterval,
        int busyZeroIntervals,
        int totalAvailableZeroIntervals,
        int maxConsecutiveZeroIntervals,
        int missingDay2Intervals,
        int availableIntervalsAnalyzed,
        int day1AvailableIntervals,
        int day2AvailableIntervals,
        Instant zeroWindowStart,
        Instant zeroWindowEnd,
        SleepingCellConfidence confidence,
        String confidenceRules,
        String detectionReason,
        String evidence,
        List<SleepingCellStreak> streaks
) {
}
