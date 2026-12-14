package com.noc.handover;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.noc.handover.repository.IngestionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class IncidentIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private IngestionRepository ingestionRepository;

    @Autowired
    private ObjectMapper objectMapper;

    private long seqCounter = 1L;

    @BeforeEach
    void resetDatabase() {
        ingestionRepository.prepareCleanSlate();
    }

    @Test
    void twoConsecutiveDownIntervalsDoNotCreateIncident() throws Exception {
        insertCell("S1-1", "S1", "CL-01", "ALPHA");
        insertKpi("S1-1", "2026-12-08T01:00:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:05:00Z", 0);

        mockMvc.perform(post("/api/incidents/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.totalCellIncidents").value(0))
                .andExpect(jsonPath("$.data.totalSiteIncidents").value(0));
    }

    @Test
    void threeConsecutiveDownIntervalsCreateIncident() throws Exception {
        insertCell("S1-1", "S1", "CL-01", "ALPHA");
        insertKpi("S1-1", "2026-12-08T01:00:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:05:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:10:00Z", 0);

        mockMvc.perform(post("/api/incidents/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.totalCellIncidents").value(1))
                .andExpect(jsonPath("$.data.totalSiteIncidents").value(1))
                .andExpect(jsonPath("$.data.incidents[0].startTimestamp").value("2026-12-08T01:00:00Z"))
                .andExpect(jsonPath("$.data.incidents[0].endTimestamp").value("2026-12-08T01:15:00Z"))
                .andExpect(jsonPath("$.data.incidents[0].durationMinutes").value(15))
                .andExpect(jsonPath("$.data.incidents[0].cellIncidents[0].downIntervalCount").value(3));
    }

    @Test
    void singleDownIntervalDoesNotCreateIncident() throws Exception {
        insertCell("S1-1", "S1", "CL-01", "ALPHA");
        insertKpi("S1-1", "2026-12-08T01:00:00Z", 300);
        insertKpi("S1-1", "2026-12-08T01:05:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:10:00Z", 300);

        mockMvc.perform(post("/api/incidents/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.totalCellIncidents").value(0))
                .andExpect(jsonPath("$.data.totalSiteIncidents").value(0));
    }

    @Test
    void missingIntervalBreaksConsecutiveDownSequence() throws Exception {
        insertCell("S1-1", "S1", "CL-01", "ALPHA");
        // 01:00, 01:05 down; 01:10 missing; 01:15, 01:20 down -> neither reaches 3
        insertKpi("S1-1", "2026-12-08T01:00:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:05:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:15:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:20:00Z", 0);

        mockMvc.perform(post("/api/incidents/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCellIncidents").value(0))
                .andExpect(jsonPath("$.data.totalSiteIncidents").value(0));

        // Add 01:25 down -> creates only one 15-min incident [01:15, 01:30)
        insertKpi("S1-1", "2026-12-08T01:25:00Z", 0);

        mockMvc.perform(post("/api/incidents/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCellIncidents").value(1))
                .andExpect(jsonPath("$.data.incidents[0].startTimestamp").value("2026-12-08T01:15:00Z"))
                .andExpect(jsonPath("$.data.incidents[0].endTimestamp").value("2026-12-08T01:30:00Z"))
                .andExpect(jsonPath("$.data.incidents[0].durationMinutes").value(15));
    }

    @Test
    void upIntervalBreaksConsecutiveDownSequence() throws Exception {
        insertCell("S1-1", "S1", "CL-01", "ALPHA");
        insertKpi("S1-1", "2026-12-08T01:00:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:05:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:10:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:15:00Z", 300);
        insertKpi("S1-1", "2026-12-08T01:20:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:25:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:30:00Z", 0);

        mockMvc.perform(post("/api/incidents/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCellIncidents").value(2))
                .andExpect(jsonPath("$.data.totalSiteIncidents").value(2));
    }

    @Test
    void overlappingIncidentsAtSameSiteMergeAndAdjacentDoNot() throws Exception {
        insertCell("S1-1", "S1", "CL-01", "BRAVO");
        insertCell("S1-2", "S1", "CL-01", "BRAVO");
        insertCell("S1-3", "S1", "CL-01", "BRAVO");

        // S1-1: [01:00, 01:15) (3 intervals)
        insertKpi("S1-1", "2026-12-08T01:00:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:05:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:10:00Z", 0);

        // S1-2: [01:10, 01:25) (3 intervals) -> overlaps S1-1
        insertKpi("S1-2", "2026-12-08T01:10:00Z", 0);
        insertKpi("S1-2", "2026-12-08T01:15:00Z", 0);
        insertKpi("S1-2", "2026-12-08T01:20:00Z", 0);

        // S1-3: [01:25, 01:40) (3 intervals) -> merely adjacent to merged [01:00, 01:25), must NOT merge
        insertKpi("S1-3", "2026-12-08T01:25:00Z", 0);
        insertKpi("S1-3", "2026-12-08T01:30:00Z", 0);
        insertKpi("S1-3", "2026-12-08T01:35:00Z", 0);

        mockMvc.perform(post("/api/incidents/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCellIncidents").value(3))
                .andExpect(jsonPath("$.data.totalSiteIncidents").value(2))
                .andExpect(jsonPath("$.data.incidents[0].startTimestamp").value("2026-12-08T01:00:00Z"))
                .andExpect(jsonPath("$.data.incidents[0].endTimestamp").value("2026-12-08T01:25:00Z"))
                .andExpect(jsonPath("$.data.incidents[0].durationMinutes").value(25))
                .andExpect(jsonPath("$.data.incidents[0].affectedCellIds.length()").value(2))
                .andExpect(jsonPath("$.data.incidents[0].cellIncidents.length()").value(2))
                .andExpect(jsonPath("$.data.incidents[1].startTimestamp").value("2026-12-08T01:25:00Z"))
                .andExpect(jsonPath("$.data.incidents[1].endTimestamp").value("2026-12-08T01:40:00Z"))
                .andExpect(jsonPath("$.data.incidents[1].affectedCellIds[0]").value("S1-3"));
    }

    @Test
    void differentSitesNeverMerge() throws Exception {
        insertCell("S1-1", "S1", "CL-01", "ALPHA");
        insertCell("S2-1", "S2", "CL-01", "ALPHA");

        // Exact same time window at two different sites
        insertKpi("S1-1", "2026-12-08T01:00:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:05:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:10:00Z", 0);
        insertKpi("S2-1", "2026-12-08T01:00:00Z", 0);
        insertKpi("S2-1", "2026-12-08T01:05:00Z", 0);
        insertKpi("S2-1", "2026-12-08T01:10:00Z", 0);

        mockMvc.perform(post("/api/incidents/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCellIncidents").value(2))
                .andExpect(jsonPath("$.data.totalSiteIncidents").value(2));
    }

    @Test
    void incidentFullyInsideMaintenanceIsPlanned() throws Exception {
        insertCell("S1-1", "S1", "CL-01", "CHARLIE");
        // Maintenance: 07:00-09:00 IST == 01:30-03:30 UTC
        insertMaintenance("CHG-1001", "S1", "Software upgrade", "2026-12-08T07:00", "2026-12-08T09:00");

        // Incident: [01:30, 01:45) UTC == [07:00, 07:15) IST -> fully inside
        insertKpi("S1-1", "2026-12-08T01:30:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:35:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:40:00Z", 0);

        mockMvc.perform(post("/api/incidents/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plannedIncidents").value(1))
                .andExpect(jsonPath("$.data.unplannedIncidents").value(0))
                .andExpect(jsonPath("$.data.incidents[0].classification").value("PLANNED"))
                .andExpect(jsonPath("$.data.incidents[0].maintenanceTicket").value("CHG-1001"));
    }

    @Test
    void incidentPartiallyOutsideMaintenanceIsUnplanned() throws Exception {
        insertCell("S1-1", "S1", "CL-01", "CHARLIE");
        // Maintenance: 07:00-07:20 IST == 01:30-01:50 UTC
        insertMaintenance("CHG-1002", "S1", "Power audit", "2026-12-08T07:00", "2026-12-08T07:20");

        // Incident: [01:40, 01:55) UTC -> extends 5 minutes past 01:50 UTC maintenance end
        insertKpi("S1-1", "2026-12-08T01:40:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:45:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:50:00Z", 0);

        mockMvc.perform(post("/api/incidents/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plannedIncidents").value(0))
                .andExpect(jsonPath("$.data.unplannedIncidents").value(1))
                .andExpect(jsonPath("$.data.incidents[0].classification").value("UNPLANNED"))
                .andExpect(jsonPath("$.data.incidents[0].maintenanceTicket").doesNotExist());
    }

    @Test
    void istMaintenanceComparedAccuratelyWithUtcKpiTimestamps() throws Exception {
        insertCell("S1-1", "S1", "CL-01", "ALPHA");
        // Maintenance: 2026-12-08 02:30 to 04:30 IST == 2026-12-07 21:00 to 23:00 UTC (crosses UTC date boundary!)
        insertMaintenance("CHG-IST", "S1", "Fibre re-route", "2026-12-08T02:30", "2026-12-08T04:30");

        // Incident on 2026-12-07T21:15Z .. 21:30Z (3 intervals inside window after IST->UTC conversion)
        insertKpi("S1-1", "2026-12-07T21:15:00Z", 0);
        insertKpi("S1-1", "2026-12-07T21:20:00Z", 0);
        insertKpi("S1-1", "2026-12-07T21:25:00Z", 0);

        mockMvc.perform(post("/api/incidents/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plannedIncidents").value(1))
                .andExpect(jsonPath("$.data.incidents[0].classification").value("PLANNED"))
                .andExpect(jsonPath("$.data.incidents[0].maintenanceTicket").value("CHG-IST"));
    }

    @Test
    void rerunningDetectionDoesNotCreateDuplicates() throws Exception {
        insertCell("S1-1", "S1", "CL-01", "ALPHA");
        insertKpi("S1-1", "2026-12-08T01:00:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:05:00Z", 0);
        insertKpi("S1-1", "2026-12-08T01:10:00Z", 0);

        mockMvc.perform(post("/api/incidents/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalSiteIncidents").value(1));

        mockMvc.perform(post("/api/incidents/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalSiteIncidents").value(1));

        mockMvc.perform(get("/api/incidents/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.totalIncidents").value(1))
                .andExpect(jsonPath("$.data.totalCellIncidents").value(1));

        mockMvc.perform(get("/api/incidents").param("classification", "INVALID"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.status").value("ERROR"));
    }

    @Test
    void fullDatasetDetectionMatchesExpectedIncidentCountsAndFilters() throws Exception {
        mockMvc.perform(post("/api/pipeline/run").param("workers", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cleanReadings").value(272912));

        MvcResult detectResult = mockMvc.perform(post("/api/incidents/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andReturn();

        JsonNode data = objectMapper.readTree(detectResult.getResponse().getContentAsString()).path("data");
        assertThat(data.path("totalCellIncidents").asLong()).isEqualTo(47L);
        assertThat(data.path("totalSiteIncidents").asLong()).isEqualTo(25L);
        assertThat(data.path("plannedIncidents").asLong()).isEqualTo(6L);
        assertThat(data.path("unplannedIncidents").asLong()).isEqualTo(19L);

        mockMvc.perform(get("/api/incidents/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.totalIncidents").value(25))
                .andExpect(jsonPath("$.data.plannedIncidents").value(6))
                .andExpect(jsonPath("$.data.unplannedIncidents").value(19))
                .andExpect(jsonPath("$.data.totalCellIncidents").value(47));

        mockMvc.perform(get("/api/incidents")
                        .param("site", "MH2611")
                        .param("classification", "PLANNED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].siteId").value("MH2611"))
                .andExpect(jsonPath("$.data[0].maintenanceTicket").value("CHG-81392"))
                .andExpect(jsonPath("$.data[0].affectedCellIds.length()").value(3));
    }

    private void insertCell(String cellId, String siteId, String cluster, String vendor) {
        jdbcTemplate.update("""
                INSERT INTO cells (cell_id, site_id, cluster, vendor, band_mhz, status, decommissioned_at)
                VALUES (?, ?, ?, ?, 1800, 'active', NULL)
                """, cellId, siteId, cluster, vendor);
    }

    private void insertMaintenance(String ticket, String siteId, String activity, String startIsoLocal, String endIsoLocal) {
        jdbcTemplate.update("""
                INSERT INTO maintenance_windows (ticket, site_id, activity, start_ist, end_ist)
                VALUES (?, ?, ?, ?, ?)
                """,
                ticket,
                siteId,
                activity,
                Timestamp.valueOf(LocalDateTime.parse(startIsoLocal)),
                Timestamp.valueOf(LocalDateTime.parse(endIsoLocal))
        );
    }

    private void insertKpi(String cellId, String tsIsoUtc, Integer availSec) {
        jdbcTemplate.update("""
                INSERT INTO kpi_clean (
                    cell_id, ts, ingest_seq, dl_bytes_total, dl_bytes_delta,
                    prb_util_raw, prb_util_pct, rrc_conn, drop_calls, call_attempts, avail_sec
                ) VALUES (?, ?, ?, 1000, 0, 10.0, 10.0, 1, 0, 1, ?)
                """,
                cellId,
                OffsetDateTime.parse(tsIsoUtc),
                seqCounter++,
                availSec
        );
    }
}
