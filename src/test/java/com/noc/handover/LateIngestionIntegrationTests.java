package com.noc.handover;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.noc.handover.model.CellRecord;
import com.noc.handover.repository.IngestionRepository;
import com.noc.handover.service.CsvIngestionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class LateIngestionIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private IngestionRepository ingestionRepository;

    @Autowired
    private CsvIngestionService csvIngestionService;

    @Autowired
    private ObjectMapper objectMapper;

    @TempDir
    Path tempDir;

    @BeforeEach
    void resetDatabase() {
        ingestionRepository.prepareCleanSlate();
    }

    @Test
    void lateCsvHandlesGapFillHigherReplaceLowerIgnoreAndDeltaRecalculation() throws Exception {
        ingestionRepository.insertCells(List.of(
                new CellRecord("C1-1", "C1", "CL-01", "ALPHA", 1800, "active", null)
        ));

        // Seed existing clean readings for C1-1:
        // 10:00 (seq 100) total=1000, delta=0
        // 10:05 MISSING (gap to be filled by late row seq 200, total=1500 -> delta=500, and 10:10 delta becomes 2000-1500=500!)
        // 10:10 (seq 102) total=2000, delta=1000 (later replaced by seq 250 total=2300 -> delta=800, and 10:15 becomes 2500-2300=200!)
        // 10:15 (seq 150) total=2500, delta=500 (late row seq 140 arrives for 10:15 -> MUST BE IGNORED!)
        insertCleanRow("C1-1", "2026-12-08T10:00:00Z", 100L, 1000L, 0L);
        insertCleanRow("C1-1", "2026-12-08T10:10:00Z", 102L, 2000L, 1000L);
        insertCleanRow("C1-1", "2026-12-08T10:15:00Z", 150L, 2500L, 500L);

        Path lateCsv = tempDir.resolve("kpi_late_test.csv");
        Files.writeString(lateCsv, String.join("\n",
                "ingest_seq,ts,cell_id,dl_bytes_total,prb_util,rrc_conn,drop_calls,call_attempts,avail_sec",
                "200,2026-12-08T10:05:00Z,C1-1,1500,15.0,3,0,5,300",   // fills missing gap
                "250,2026-12-08T10:10:00Z,C1-1,2300,20.0,4,0,6,300",   // replaces seq 102
                "140,2026-12-08T10:15:00Z,C1-1,9999,99.0,9,0,9,300"    // lower seq 140 < 150 -> ignored!
        ));

        CsvIngestionService.LateIngestionExecution firstRun = csvIngestionService.ingestLateKpi(lateCsv);
        assertThat(firstRun.rawRowsRead()).isEqualTo(3L);
        assertThat(firstRun.insertedCount()).isEqualTo(1L);
        assertThat(firstRun.replacedCount()).isEqualTo(1L);
        assertThat(firstRun.ignoredCount()).isEqualTo(1L);
        assertThat(firstRun.cleanReadings()).isEqualTo(4L);

        // Verify deltas and sequence winners
        assertRow("C1-1", "2026-12-08T10:00:00Z", 100L, 1000L, 0L);
        assertRow("C1-1", "2026-12-08T10:05:00Z", 200L, 1500L, 500L);
        assertRow("C1-1", "2026-12-08T10:10:00Z", 250L, 2300L, 800L);
        assertRow("C1-1", "2026-12-08T10:15:00Z", 150L, 2500L, 200L);

        // Idempotent re-run: all 3 rows have <= existing seq -> 0 inserted, 0 replaced, 3 ignored
        CsvIngestionService.LateIngestionExecution secondRun = csvIngestionService.ingestLateKpi(lateCsv);
        assertThat(secondRun.insertedCount()).isEqualTo(0L);
        assertThat(secondRun.replacedCount()).isEqualTo(0L);
        assertThat(secondRun.ignoredCount()).isEqualTo(3L);
        assertThat(secondRun.cleanReadings()).isEqualTo(4L);
    }

    @Test
    void fullDatasetLateIngestionRecomputesTrafficIncidentsAndSleepingCellsIdempotently() throws Exception {
        mockMvc.perform(post("/api/pipeline/run").param("workers", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cleanReadings").value(272912));

        MvcResult lateResult = mockMvc.perform(post("/api/pipeline/ingest-late"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andReturn();

        JsonNode data = objectMapper.readTree(lateResult.getResponse().getContentAsString()).path("data");
        assertThat(data.path("rawRowsRead").asLong()).isEqualTo(99L);
        assertThat(data.path("insertedCount").asLong()).isEqualTo(75L);
        assertThat(data.path("replacedCount").asLong()).isEqualTo(24L);
        assertThat(data.path("ignoredCount").asLong()).isEqualTo(0L);
        assertThat(data.path("cleanReadings").asLong()).isEqualTo(272987L);
        assertThat(data.path("totalTrafficGb").asDouble()).isCloseTo(64639.69, within(0.01));
        assertThat(data.path("meanPrbPercent").asDouble()).isCloseTo(42.09, within(0.01));
        assertThat(data.path("totalCellIncidents").asLong()).isEqualTo(50L);
        assertThat(data.path("totalSiteIncidents").asLong()).isEqualTo(26L);
        assertThat(data.path("unplannedIncidents").asLong()).isEqualTo(20L);
        assertThat(data.path("sleepingCellSuspects").asLong()).isEqualTo(5L);

        // Verify new MH1899 unplanned site incident from kpi_late.csv is present
        mockMvc.perform(get("/api/incidents").param("site", "MH1899"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].classification").value("UNPLANNED"))
                .andExpect(jsonPath("$.data[0].affectedCellIds.length()").value(3));

        // Repeated late-file ingestion must be idempotent
        mockMvc.perform(post("/api/pipeline/ingest-late"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.rawRowsRead").value(99))
                .andExpect(jsonPath("$.data.insertedCount").value(0))
                .andExpect(jsonPath("$.data.replacedCount").value(0))
                .andExpect(jsonPath("$.data.ignoredCount").value(99))
                .andExpect(jsonPath("$.data.cleanReadings").value(272987))
                .andExpect(jsonPath("$.data.totalSiteIncidents").value(26))
                .andExpect(jsonPath("$.data.unplannedIncidents").value(20));
    }

    private void insertCleanRow(String cellId, String tsIsoUtc, long seq, long total, long delta) {
        jdbcTemplate.update("""
                INSERT INTO kpi_clean (
                    cell_id, ts, ingest_seq, dl_bytes_total, dl_bytes_delta,
                    prb_util_raw, prb_util_pct, rrc_conn, drop_calls, call_attempts, avail_sec
                ) VALUES (?, ?, ?, ?, ?, 10.0, 10.0, 1, 0, 1, 300)
                """, cellId, OffsetDateTime.parse(tsIsoUtc), seq, total, delta);
    }

    private void assertRow(String cellId, String tsIsoUtc, long expectedSeq, long expectedTotal, long expectedDelta) {
        var row = jdbcTemplate.queryForMap(
                "SELECT ingest_seq, dl_bytes_total, dl_bytes_delta FROM kpi_clean WHERE cell_id = ? AND ts = ?",
                cellId, OffsetDateTime.parse(tsIsoUtc)
        );
        assertThat(((Number) row.get("INGEST_SEQ")).longValue()).isEqualTo(expectedSeq);
        assertThat(((Number) row.get("DL_BYTES_TOTAL")).longValue()).isEqualTo(expectedTotal);
        assertThat(((Number) row.get("DL_BYTES_DELTA")).longValue()).isEqualTo(expectedDelta);
    }
}
