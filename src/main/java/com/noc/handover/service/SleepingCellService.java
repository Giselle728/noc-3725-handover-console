package com.noc.handover.service;

import com.noc.handover.model.CellTrafficReading;
import com.noc.handover.model.SleepingCellConfidence;
import com.noc.handover.model.SleepingCellDetectionResult;
import com.noc.handover.model.SleepingCellStreak;
import com.noc.handover.model.SleepingCellSummary;
import com.noc.handover.model.SleepingCellSuspect;
import com.noc.handover.repository.SleepingCellRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Detects sleeping-cell suspects by comparing Day 2 zero-traffic available intervals
 * against each cell's Day 1 historical baseline per time-of-day slot.
 */
@Service
public class SleepingCellService {

    private static final Logger log = LoggerFactory.getLogger(SleepingCellService.class);

    public static final double BYTES_PER_DECIMAL_GB = 1_000_000_000.0;
    public static final double BYTES_PER_DECIMAL_MB = 1_000_000.0;
    public static final double MIN_BASELINE_AVG_BYTES_PER_INTERVAL = 25_000_000.0; // 25 MB / 5-min (~667 kbps)
    public static final double BUSY_SLOT_MIN_RATIO_OF_CELL_AVG = 0.50;
    public static final long BUSY_SLOT_MIN_BYTES = 10_000_000L; // 10 MB / 5-min
    public static final int MIN_BUSY_ZERO_INTERVALS = 6; // >= 30 minutes
    public static final double MAX_TRAFFIC_CHANGE_PERCENT = -5.0;

    public static final String HIGH_CONFIDENCE_RULE =
            "HIGH: active cell with Day 1 baseline avg >= 25.0 MB/5m, busyZeroIntervals >= 24, maxConsecutiveStreak >= 12, and Day 2 trafficChange <= -15.0%.";
    public static final String MEDIUM_CONFIDENCE_RULE =
            "MEDIUM: active cell with Day 1 baseline avg >= 25.0 MB/5m, busyZeroIntervals >= 6, and Day 2 trafficChange <= -5.0% (below HIGH streak/drop thresholds).";

    private static final Duration INTERVAL_STEP = Duration.ofMinutes(5);

    private final SleepingCellRepository sleepingCellRepository;

    public SleepingCellService(SleepingCellRepository sleepingCellRepository) {
        this.sleepingCellRepository = sleepingCellRepository;
    }

    @Transactional
    public SleepingCellDetectionResult detectSleepingCells() {
        List<CellTrafficReading> allReadings = sleepingCellRepository.loadOrderedTrafficReadings();
        if (allReadings.isEmpty()) {
            sleepingCellRepository.replaceSuspects(List.of());
            return new SleepingCellDetectionResult(0L, 0L, 0L, 0L, List.of());
        }

        TreeSet<LocalDate> dates = new TreeSet<>();
        Map<String, List<CellTrafficReading>> byCell = new LinkedHashMap<>();
        for (CellTrafficReading reading : allReadings) {
            dates.add(reading.ts().atOffset(ZoneOffset.UTC).toLocalDate());
            byCell.computeIfAbsent(reading.cellId(), k -> new ArrayList<>()).add(reading);
        }

        if (dates.size() < 2) {
            sleepingCellRepository.replaceSuspects(List.of());
            return new SleepingCellDetectionResult(0L, 0L, 0L, 0L, List.of());
        }

        LocalDate day1 = dates.first();
        LocalDate day2 = dates.higher(day1);

        Instant day2ObservedStart = null;
        Instant day2ObservedEnd = null;
        for (CellTrafficReading reading : allReadings) {
            if (reading.ts().atOffset(ZoneOffset.UTC).toLocalDate().equals(day2)) {
                if (day2ObservedStart == null || reading.ts().isBefore(day2ObservedStart)) {
                    day2ObservedStart = reading.ts();
                }
                if (day2ObservedEnd == null || reading.ts().isAfter(day2ObservedEnd)) {
                    day2ObservedEnd = reading.ts();
                }
            }
        }
        int expectedDay2Slots = (day2ObservedStart != null && day2ObservedEnd != null)
                ? (int) (Duration.between(day2ObservedStart, day2ObservedEnd).toMinutes() / 5) + 1
                : 0;

        long activeCellsAnalyzed = 0L;
        List<SleepingCellSuspect> suspects = new ArrayList<>();

        for (List<CellTrafficReading> cellReadings : byCell.values()) {
            CellTrafficReading first = cellReadings.get(0);
            if (!"active".equalsIgnoreCase(first.status())) {
                continue;
            }
            activeCellsAnalyzed++;

            SleepingCellSuspect suspect = evaluateCell(cellReadings, day1, day2, expectedDay2Slots);
            if (suspect != null) {
                suspects.add(suspect);
            }
        }

        suspects.sort(Comparator
                .comparingInt(SleepingCellSuspect::busyZeroIntervals).reversed()
                .thenComparingDouble(SleepingCellSuspect::trafficChangePercent)
                .thenComparing(SleepingCellSuspect::cellId));

        sleepingCellRepository.replaceSuspects(suspects);

        long highCount = suspects.stream()
                .filter(s -> s.confidence() == SleepingCellConfidence.HIGH)
                .count();
        long mediumCount = suspects.size() - highCount;

        log.info(
                "Sleeping-cell detection completed: activeCellsAnalyzed={}, suspects={}, high={}, medium={}, day1={}, day2={}",
                activeCellsAnalyzed, suspects.size(), highCount, mediumCount, day1, day2
        );

        return new SleepingCellDetectionResult(
                activeCellsAnalyzed,
                suspects.size(),
                highCount,
                mediumCount,
                suspects
        );
    }

    public List<SleepingCellSuspect> getSuspects(String cluster, String site, String vendor) {
        return sleepingCellRepository.findSuspects(cluster, site, vendor);
    }

    public SleepingCellSummary getSummary(String cluster, String site, String vendor) {
        return sleepingCellRepository.getSummary(cluster, site, vendor);
    }

    private SleepingCellSuspect evaluateCell(
            List<CellTrafficReading> readings,
            LocalDate day1,
            LocalDate day2,
            int expectedDay2Slots
    ) {
        CellTrafficReading meta = readings.get(0);

        long day1TotalBytes = 0L;
        long day2TotalBytes = 0L;
        long day1MeasurableAvailableBytes = 0L;
        int day1AvailableCount = 0;
        int day1MeasurableAvailableCount = 0;
        int day2AvailableCount = 0;
        int day2TotalPresentCount = 0;

        // Time-of-day (HH:mm) -> Day 1 traffic bytes (only for available intervals after R3 initial anchor)
        Map<LocalTime, Long> day1SlotTraffic = new HashMap<>();
        List<Day2Observation> day2Observations = new ArrayList<>();

        for (int i = 0; i < readings.size(); i++) {
            CellTrafficReading r = readings.get(i);
            LocalDate readingDate = r.ts().atOffset(ZoneOffset.UTC).toLocalDate();
            boolean isAvailable = r.availSec() != null && r.availSec() > 0;
            boolean isInitialAnchor = (i == 0);

            if (readingDate.equals(day1)) {
                day1TotalBytes += r.dlBytesDelta();
                if (isAvailable) {
                    day1AvailableCount++;
                    if (!isInitialAnchor) {
                        day1MeasurableAvailableCount++;
                        day1MeasurableAvailableBytes += r.dlBytesDelta();
                        LocalTime slot = r.ts().atOffset(ZoneOffset.UTC).toLocalTime();
                        day1SlotTraffic.put(slot, r.dlBytesDelta());
                    }
                }
            } else if (readingDate.equals(day2)) {
                day2TotalPresentCount++;
                day2TotalBytes += r.dlBytesDelta();
                if (isAvailable) {
                    day2AvailableCount++;
                }
                day2Observations.add(new Day2Observation(r, isAvailable, isInitialAnchor));
            }
        }

        if (day1MeasurableAvailableCount == 0 || day2AvailableCount == 0 || day1TotalBytes <= 0L) {
            return null;
        }

        double day1AvgBytes = (double) day1MeasurableAvailableBytes / day1MeasurableAvailableCount;
        // Exclude naturally low-traffic cells
        if (day1AvgBytes < MIN_BASELINE_AVG_BYTES_PER_INTERVAL) {
            return null;
        }

        double busySlotThreshold = Math.max(
                (double) BUSY_SLOT_MIN_BYTES,
                BUSY_SLOT_MIN_RATIO_OF_CELL_AVG * day1AvgBytes
        );

        int busyZeroIntervals = 0;
        int totalAvailableZeroIntervals = 0;
        int maxConsecutiveBusyZero = 0;
        List<SleepingCellStreak> streaks = new ArrayList<>();

        Instant streakStart = null;
        Instant streakLast = null;
        int streakCount = 0;
        Instant firstBusyZeroTs = null;
        Instant lastBusyZeroTs = null;

        for (Day2Observation obs : day2Observations) {
            CellTrafficReading r = obs.reading();

            // Unavailable intervals (avail_sec = 0 or NULL) or R3 initial anchor break any active streak
            if (!obs.available() || obs.initialAnchor()) {
                if (streakCount > 0) {
                    streaks.add(buildStreak(streakStart, streakLast, streakCount));
                    streakStart = null;
                    streakLast = null;
                    streakCount = 0;
                }
                continue;
            }

            if (r.dlBytesDelta() == 0L) {
                totalAvailableZeroIntervals++;
                LocalTime slot = r.ts().atOffset(ZoneOffset.UTC).toLocalTime();
                Long day1SlotBytes = day1SlotTraffic.get(slot);

                // Only classify as normally busy when matching Day 1 slot exists and meets busy threshold
                if (day1SlotBytes != null && day1SlotBytes >= busySlotThreshold) {
                    busyZeroIntervals++;
                    if (firstBusyZeroTs == null) {
                        firstBusyZeroTs = r.ts();
                    }
                    lastBusyZeroTs = r.ts();

                    if (streakCount == 0) {
                        streakStart = r.ts();
                        streakLast = r.ts();
                        streakCount = 1;
                    } else if (Duration.between(streakLast, r.ts()).equals(INTERVAL_STEP)) {
                        streakLast = r.ts();
                        streakCount++;
                    } else {
                        // Missing intermediate 5-minute interval breaks the consecutive streak
                        streaks.add(buildStreak(streakStart, streakLast, streakCount));
                        streakStart = r.ts();
                        streakLast = r.ts();
                        streakCount = 1;
                    }
                    if (streakCount > maxConsecutiveBusyZero) {
                        maxConsecutiveBusyZero = streakCount;
                    }
                } else {
                    if (streakCount > 0) {
                        streaks.add(buildStreak(streakStart, streakLast, streakCount));
                        streakStart = null;
                        streakLast = null;
                        streakCount = 0;
                    }
                }
            } else {
                // Positive traffic delta breaks any active zero-traffic streak
                if (streakCount > 0) {
                    streaks.add(buildStreak(streakStart, streakLast, streakCount));
                    streakStart = null;
                    streakLast = null;
                    streakCount = 0;
                }
            }
        }

        if (streakCount > 0) {
            streaks.add(buildStreak(streakStart, streakLast, streakCount));
        }

        double day1TrafficGb = day1TotalBytes / BYTES_PER_DECIMAL_GB;
        double day2TrafficGb = day2TotalBytes / BYTES_PER_DECIMAL_GB;
        double trafficChangePercent = ((day2TrafficGb - day1TrafficGb) / day1TrafficGb) * 100.0;

        if (busyZeroIntervals < MIN_BUSY_ZERO_INTERVALS || trafficChangePercent > MAX_TRAFFIC_CHANGE_PERCENT) {
            return null;
        }

        boolean isHigh = busyZeroIntervals >= 24
                && trafficChangePercent <= -15.0
                && maxConsecutiveBusyZero >= 12;
        SleepingCellConfidence confidence = isHigh
                ? SleepingCellConfidence.HIGH
                : SleepingCellConfidence.MEDIUM;
        String confidenceRules = isHigh ? HIGH_CONFIDENCE_RULE : MEDIUM_CONFIDENCE_RULE;

        int missingDay2Intervals = Math.max(0, expectedDay2Slots - day2TotalPresentCount);
        double day1AvgMb = day1AvgBytes / BYTES_PER_DECIMAL_MB;
        Instant zeroWindowEnd = lastBusyZeroTs != null ? lastBusyZeroTs.plus(INTERVAL_STEP) : null;

        String detectionReason = String.format(
                "Sustained zero DL traffic across %d normally busy intervals on Day 2 (%d streak(s), max streak %d) while avail_sec > 0; daily traffic dropped %.2f%%.",
                busyZeroIntervals, streaks.size(), maxConsecutiveBusyZero, trafficChangePercent
        );
        String evidence = String.format(
                "Day 1: %.2f GB (avg %.2f MB/5m), Day 2: %.2f GB (%.2f%%), %d busy zero-traffic slots (%s to %s), longest streak %d, %d missing Day 2 intervals, %d available intervals analyzed.",
                day1TrafficGb, day1AvgMb, day2TrafficGb, trafficChangePercent,
                busyZeroIntervals, firstBusyZeroTs, zeroWindowEnd, maxConsecutiveBusyZero,
                missingDay2Intervals, day1AvailableCount + day2AvailableCount
        );

        return new SleepingCellSuspect(
                meta.cellId(),
                meta.siteId(),
                meta.cluster(),
                meta.vendor(),
                day1TrafficGb,
                day2TrafficGb,
                trafficChangePercent,
                day1AvgMb,
                busyZeroIntervals,
                totalAvailableZeroIntervals,
                maxConsecutiveBusyZero,
                missingDay2Intervals,
                day1AvailableCount + day2AvailableCount,
                day1AvailableCount,
                day2AvailableCount,
                firstBusyZeroTs,
                zeroWindowEnd,
                confidence,
                confidenceRules,
                detectionReason,
                evidence,
                List.copyOf(streaks)
        );
    }

    private static SleepingCellStreak buildStreak(Instant start, Instant lastInclusive, int count) {
        Instant exclusiveEnd = lastInclusive.plus(INTERVAL_STEP);
        long durationMinutes = Duration.between(start, exclusiveEnd).toMinutes();
        return new SleepingCellStreak(start, exclusiveEnd, count, durationMinutes);
    }

    private record Day2Observation(CellTrafficReading reading, boolean available, boolean initialAnchor) {
    }
}
