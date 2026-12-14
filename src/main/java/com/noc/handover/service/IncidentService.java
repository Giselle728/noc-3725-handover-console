package com.noc.handover.service;

import com.noc.handover.model.CellAvailabilityReading;
import com.noc.handover.model.CellIncident;
import com.noc.handover.model.IncidentClassification;
import com.noc.handover.model.IncidentDetectionResult;
import com.noc.handover.model.IncidentSummary;
import com.noc.handover.model.MaintenanceRecord;
import com.noc.handover.model.SiteIncident;
import com.noc.handover.repository.IncidentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Detects cell-level outage streaks (R4/R5), merges overlapping site-level incidents,
 * classifies PLANNED vs UNPLANNED against IST maintenance windows, and persists results.
 */
@Service
public class IncidentService {

    public static final int MIN_CONSECUTIVE_DOWN_INTERVALS = 3;

    private static final Logger log = LoggerFactory.getLogger(IncidentService.class);
    private static final Duration INTERVAL_STEP = Duration.ofMinutes(5);
    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");

    private final IncidentRepository incidentRepository;

    public IncidentService(IncidentRepository incidentRepository) {
        this.incidentRepository = incidentRepository;
    }

    @Transactional
    public IncidentDetectionResult detectIncidents() {
        List<CellAvailabilityReading> readings = incidentRepository.loadOrderedAvailabilityReadings();
        List<MaintenanceRecord> maintenanceWindows = incidentRepository.loadMaintenanceWindows();

        List<CellIncidentDraft> cellDrafts = detectCellIncidents(readings);
        List<SiteIncidentDraft> siteDrafts = mergeSiteIncidents(cellDrafts);
        List<SiteIncident> persistedIncidents = classifyAndAssignIds(siteDrafts, maintenanceWindows);

        incidentRepository.replaceIncidents(persistedIncidents);

        long plannedCount = persistedIncidents.stream()
                .filter(i -> i.classification() == IncidentClassification.PLANNED)
                .count();
        long unplannedCount = persistedIncidents.size() - plannedCount;

        log.info(
                "Incident detection completed: cellIncidents={}, siteIncidents={}, planned={}, unplanned={}",
                cellDrafts.size(), persistedIncidents.size(), plannedCount, unplannedCount
        );

        return new IncidentDetectionResult(
                cellDrafts.size(),
                persistedIncidents.size(),
                plannedCount,
                unplannedCount,
                persistedIncidents
        );
    }

    public List<SiteIncident> getIncidents(
            String cluster,
            String site,
            String vendor,
            String classificationParam
    ) {
        IncidentClassification classification = parseClassification(classificationParam);
        return incidentRepository.findIncidents(cluster, site, vendor, classification);
    }

    public IncidentSummary getSummary(
            String cluster,
            String site,
            String vendor,
            String classificationParam
    ) {
        IncidentClassification classification = parseClassification(classificationParam);
        return incidentRepository.getSummary(cluster, site, vendor, classification);
    }

    private List<CellIncidentDraft> detectCellIncidents(List<CellAvailabilityReading> readings) {
        List<CellIncidentDraft> drafts = new ArrayList<>();
        if (readings.isEmpty()) {
            return drafts;
        }

        String currentCellId = null;
        String currentSiteId = null;
        String currentCluster = null;
        String currentVendor = null;
        Instant streakStart = null;
        Instant streakLast = null;
        int downCount = 0;

        for (CellAvailabilityReading reading : readings) {
            if (!reading.cellId().equals(currentCellId)) {
                if (downCount >= MIN_CONSECUTIVE_DOWN_INTERVALS) {
                    drafts.add(buildCellDraft(
                            currentCellId, currentSiteId, currentCluster, currentVendor,
                            streakStart, streakLast, downCount
                    ));
                }
                currentCellId = reading.cellId();
                currentSiteId = reading.siteId();
                currentCluster = reading.cluster();
                currentVendor = reading.vendor();
                streakStart = null;
                streakLast = null;
                downCount = 0;
            }

            boolean isDown = reading.availSec() != null && reading.availSec() == 0;
            if (!isDown) {
                if (downCount >= MIN_CONSECUTIVE_DOWN_INTERVALS) {
                    drafts.add(buildCellDraft(
                            currentCellId, currentSiteId, currentCluster, currentVendor,
                            streakStart, streakLast, downCount
                    ));
                }
                streakStart = null;
                streakLast = null;
                downCount = 0;
                continue;
            }

            if (downCount == 0) {
                streakStart = reading.ts();
                streakLast = reading.ts();
                downCount = 1;
            } else if (Duration.between(streakLast, reading.ts()).equals(INTERVAL_STEP)) {
                streakLast = reading.ts();
                downCount++;
            } else {
                // Gap != 5 minutes breaks the consecutive-down sequence
                if (downCount >= MIN_CONSECUTIVE_DOWN_INTERVALS) {
                    drafts.add(buildCellDraft(
                            currentCellId, currentSiteId, currentCluster, currentVendor,
                            streakStart, streakLast, downCount
                    ));
                }
                streakStart = reading.ts();
                streakLast = reading.ts();
                downCount = 1;
            }
        }

        if (downCount >= MIN_CONSECUTIVE_DOWN_INTERVALS) {
            drafts.add(buildCellDraft(
                    currentCellId, currentSiteId, currentCluster, currentVendor,
                    streakStart, streakLast, downCount
            ));
        }
        return drafts;
    }

    private CellIncidentDraft buildCellDraft(
            String cellId,
            String siteId,
            String cluster,
            String vendor,
            Instant streakStart,
            Instant streakLast,
            int downCount
    ) {
        Instant exclusiveEnd = streakLast.plus(INTERVAL_STEP);
        long durationMinutes = Duration.between(streakStart, exclusiveEnd).toMinutes();
        return new CellIncidentDraft(
                cellId, siteId, cluster, vendor,
                streakStart, exclusiveEnd, durationMinutes, downCount
        );
    }

    private List<SiteIncidentDraft> mergeSiteIncidents(List<CellIncidentDraft> cellDrafts) {
        Map<String, List<CellIncidentDraft>> bySite = new HashMap<>();
        for (CellIncidentDraft draft : cellDrafts) {
            bySite.computeIfAbsent(draft.siteId(), k -> new ArrayList<>()).add(draft);
        }

        Comparator<CellIncidentDraft> order = Comparator
                .comparing(CellIncidentDraft::startTimestamp)
                .thenComparing(CellIncidentDraft::endTimestamp)
                .thenComparing(CellIncidentDraft::cellId);

        List<SiteIncidentDraft> merged = new ArrayList<>();
        for (Map.Entry<String, List<CellIncidentDraft>> entry : bySite.entrySet()) {
            List<CellIncidentDraft> siteCells = entry.getValue();
            siteCells.sort(order);

            CellIncidentDraft first = siteCells.get(0);
            Instant curStart = first.startTimestamp();
            Instant curEnd = first.endTimestamp();
            List<CellIncidentDraft> group = new ArrayList<>();
            group.add(first);

            for (int i = 1; i < siteCells.size(); i++) {
                CellIncidentDraft next = siteCells.get(i);
                // Strictly overlapping (next.start < curEnd); merely adjacent intervals (next.start == curEnd) do not merge
                if (next.startTimestamp().isBefore(curEnd)) {
                    if (next.endTimestamp().isAfter(curEnd)) {
                        curEnd = next.endTimestamp();
                    }
                    group.add(next);
                } else {
                    merged.add(buildSiteDraft(first.siteId(), first.cluster(), first.vendor(), curStart, curEnd, group));
                    curStart = next.startTimestamp();
                    curEnd = next.endTimestamp();
                    group = new ArrayList<>();
                    group.add(next);
                }
            }
            merged.add(buildSiteDraft(first.siteId(), first.cluster(), first.vendor(), curStart, curEnd, group));
        }

        merged.sort(Comparator
                .comparing(SiteIncidentDraft::startTimestamp)
                .thenComparing(SiteIncidentDraft::siteId));
        return merged;
    }

    private SiteIncidentDraft buildSiteDraft(
            String siteId,
            String cluster,
            String vendor,
            Instant start,
            Instant end,
            List<CellIncidentDraft> group
    ) {
        long durationMinutes = Duration.between(start, end).toMinutes();
        return new SiteIncidentDraft(siteId, cluster, vendor, start, end, durationMinutes, group);
    }

    private List<SiteIncident> classifyAndAssignIds(
            List<SiteIncidentDraft> siteDrafts,
            List<MaintenanceRecord> maintenanceWindows
    ) {
        Map<String, List<MaintenanceWindowUtc>> windowsBySite = new HashMap<>();
        for (MaintenanceRecord mw : maintenanceWindows) {
            Instant startUtc = mw.startIst().atZone(IST_ZONE).toInstant();
            Instant endUtc = mw.endIst().atZone(IST_ZONE).toInstant();
            windowsBySite.computeIfAbsent(mw.siteId(), k -> new ArrayList<>())
                    .add(new MaintenanceWindowUtc(mw.ticket(), mw.activity(), startUtc, endUtc));
        }

        List<SiteIncident> result = new ArrayList<>(siteDrafts.size());
        int siteSeq = 1;
        int cellSeq = 1;

        for (SiteIncidentDraft siteDraft : siteDrafts) {
            String siteIncidentId = String.format("INC-%04d", siteSeq++);

            MaintenanceWindowUtc matchedWindow = findCoveringWindow(
                    windowsBySite.getOrDefault(siteDraft.siteId(), List.of()),
                    siteDraft.startTimestamp(),
                    siteDraft.endTimestamp()
            );

            IncidentClassification classification = matchedWindow != null
                    ? IncidentClassification.PLANNED
                    : IncidentClassification.UNPLANNED;

            List<CellIncident> cellIncidents = new ArrayList<>(siteDraft.cells().size());
            for (CellIncidentDraft cd : siteDraft.cells()) {
                String cellIncidentId = String.format("CELL-INC-%04d", cellSeq++);
                cellIncidents.add(new CellIncident(
                        cellIncidentId,
                        cd.cellId(),
                        cd.siteId(),
                        cd.cluster(),
                        cd.vendor(),
                        cd.startTimestamp(),
                        cd.endTimestamp(),
                        cd.durationMinutes(),
                        cd.downIntervalCount()
                ));
            }

            List<String> affectedCellIds = cellIncidents.stream()
                    .map(CellIncident::cellId)
                    .distinct()
                    .sorted()
                    .toList();

            result.add(new SiteIncident(
                    siteIncidentId,
                    siteDraft.siteId(),
                    siteDraft.cluster(),
                    siteDraft.vendor(),
                    siteDraft.startTimestamp(),
                    siteDraft.endTimestamp(),
                    siteDraft.durationMinutes(),
                    classification,
                    matchedWindow != null ? matchedWindow.ticket() : null,
                    matchedWindow != null ? matchedWindow.activity() : null,
                    affectedCellIds,
                    cellIncidents
            ));
        }
        return result;
    }

    private MaintenanceWindowUtc findCoveringWindow(
            List<MaintenanceWindowUtc> windows,
            Instant incidentStart,
            Instant incidentEnd
    ) {
        for (MaintenanceWindowUtc window : windows) {
            if (!incidentStart.isBefore(window.startUtc()) && !incidentEnd.isAfter(window.endUtc())) {
                return window;
            }
        }
        return null;
    }

    private IncidentClassification parseClassification(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return IncidentClassification.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "Invalid classification '" + raw + "'. Expected PLANNED or UNPLANNED."
            );
        }
    }

    private record CellIncidentDraft(
            String cellId,
            String siteId,
            String cluster,
            String vendor,
            Instant startTimestamp,
            Instant endTimestamp,
            long durationMinutes,
            int downIntervalCount
    ) {
    }

    private record SiteIncidentDraft(
            String siteId,
            String cluster,
            String vendor,
            Instant startTimestamp,
            Instant endTimestamp,
            long durationMinutes,
            List<CellIncidentDraft> cells
    ) {
    }

    private record MaintenanceWindowUtc(
            String ticket,
            String activity,
            Instant startUtc,
            Instant endUtc
    ) {
    }
}
