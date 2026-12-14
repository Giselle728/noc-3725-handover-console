package com.noc.handover.model;

import java.time.Instant;

/**
 * Uninterrupted consecutive 5-minute streak of normally busy available zero-traffic intervals.
 */
public record SleepingCellStreak(
        Instant startTimestamp,
        Instant endTimestamp,
        int intervalCount,
        long durationMinutes
) {
}
