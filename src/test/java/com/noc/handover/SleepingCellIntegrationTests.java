package com.noc.handover;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.noc.handover.model.CellRecord;
import com.noc.handover.model.KpiStagingRow;
import com.noc.handover.repository.IngestionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SleepingCellIntegrationTests {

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
    void normallyBusyCellWithRepeatedAvailableZeroTrafficIsDetected() throws Exception {
        insertCell("S1-1", "S1", "CL-01", "ALPHA", "active");
        // Day 1: 12 intervals (10:00..10:55), first anchor = 0, next 11 = 150 MB each
        seedDaySeries("S1-1", "2026-12-07T10:00:00Z", 12, 150_000_000L, 300, true);
        // Day 2: first 4 normal (150 MB), next 8 = 0 bytes with avail_sec=300
        seedDaySeries("S1-1", "2026-12-08T10:00:00Z", 4, 150_000_000L, 300, false);
        seedDaySeries("S1-1", "2026-12-08T10:20:00Z", 8, 0L, 300, false);

        mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.suspectCount").value(1))
                .andExpect(jsonPath("$.data.suspects[0].cellId").value("S1-1"))
                .andExpect(jsonPath("$.data.suspects[0].busyZeroIntervals").value(8))
                .andExpect(jsonPath("$.data.suspects[0].maxConsecutiveZeroIntervals").value(8))
                .andExpect(jsonPath("$.data.suspects[0].availableIntervalsAnalyzed").value(24));
    }

    @Test
    void naturallyLowTrafficCellIsNotFlagged() throws Exception {
        insertCell("LOW-1", "LOW", "CL-02", "BRAVO", "active");
        // Day 1: 12 intervals carrying only 2 MB each (avg ~2 MB < 25 MB threshold)
        seedDaySeries("LOW-1", "2026-12-07T10:00:00Z", 12, 2_000_000L, 300, true);
        // Day 2: 12 intervals at 0 bytes while available
        seedDaySeries("LOW-1", "2026-12-08T10:00:00Z", 12, 0L, 300, false);

        mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.suspectCount").value(0));
    }

    @Test
    void missingKpiReadingsAreNotTreatedAsZeroTraffic() throws Exception {
        insertCell("MISS-1", "MISS", "CL-01", "ALPHA", "active");
        // Day 1: 12 intervals at 150 MB each
        seedDaySeries("MISS-1", "2026-12-07T10:00:00Z", 12, 150_000_000L, 300, true);
        // Day 2: only 3 normal readings present (10:00..10:10), remaining 9 missing -> traffic dropped due to missing rows, not zero-traffic rows
        seedDaySeries("MISS-1", "2026-12-08T10:00:00Z", 3, 150_000_000L, 300, false);

        mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suspectCount").value(0));
    }

    @Test
    void downtimeIntervalsAreExcludedFromSleepingCellDetection() throws Exception {
        insertCell("DOWN-1", "DOWN", "CL-03", "CHARLIE", "active");
        seedDaySeries("DOWN-1", "2026-12-07T10:00:00Z", 12, 150_000_000L, 300, true);
        // Day 2: 4 normal available readings, 8 readings with avail_sec=0 and 0 bytes (outage, not sleeping!)
        seedDaySeries("DOWN-1", "2026-12-08T10:00:00Z", 4, 150_000_000L, 300, false);
        seedDaySeries("DOWN-1", "2026-12-08T10:20:00Z", 8, 0L, 0, false);

        mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suspectCount").value(0));
    }

    @Test
    void decommissionedCellsAreExcluded() throws Exception {
        insertCell("DEC-1", "DEC", "CL-04", "ALPHA", "decommissioned");
        seedDaySeries("DEC-1", "2026-12-07T10:00:00Z", 12, 150_000_000L, 300, true);
        seedDaySeries("DEC-1", "2026-12-08T10:00:00Z", 12, 0L, 300, false);

        mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cellsAnalyzed").value(0))
                .andExpect(jsonPath("$.data.suspectCount").value(0));
    }

    @Test
    void day1QuietSlotsZeroOnDay2DoNotTriggerFalsePositive() throws Exception {
        insertCell("NIGHT-1", "NIGHT", "CL-05", "BRAVO", "active");
        // Day 1: 8 quiet night slots with 0 bytes (04:00..04:35), 10 busy slots with 200 MB (10:00..10:45)
        seedDaySeries("NIGHT-1", "2026-12-07T04:00:00Z", 8, 0L, 300, true);
        seedDaySeries("NIGHT-1", "2026-12-07T10:00:00Z", 10, 200_000_000L, 300, false);

        // Day 2: same 8 quiet night slots with 0 bytes, same 10 busy slots with 190 MB
        seedDaySeries("NIGHT-1", "2026-12-08T04:00:00Z", 8, 0L, 300, false);
        seedDaySeries("NIGHT-1", "2026-12-08T10:00:00Z", 10, 190_000_000L, 300, false);

        mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suspectCount").value(0));
    }

    @Test
    void ordinaryTrafficFluctuationsDoNotTriggerFalsePositives() throws Exception {
        insertCell("FLUCT-1", "FLUCT", "CL-06", "CHARLIE", "active");
        // Day 1: 12 busy slots at 200 MB
        seedDaySeries("FLUCT-1", "2026-12-07T10:00:00Z", 12, 200_000_000L, 300, true);
        // Day 2: 12 busy slots fluctuating down ~12% (176 MB each, never zero)
        seedDaySeries("FLUCT-1", "2026-12-08T10:00:00Z", 12, 176_000_000L, 300, false);

        mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suspectCount").value(0));
    }

    @Test
    void rerunningDetectionDoesNotCreateDuplicatesAndPreservesApiContract() throws Exception {
        insertCell("S1-1", "S1", "CL-01", "ALPHA", "active");
        seedDaySeries("S1-1", "2026-12-07T10:00:00Z", 12, 150_000_000L, 300, true);
        seedDaySeries("S1-1", "2026-12-08T10:00:00Z", 4, 150_000_000L, 300, false);
        seedDaySeries("S1-1", "2026-12-08T10:20:00Z", 8, 0L, 300, false);

        mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.suspectCount").value(1));

        mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.suspectCount").value(1));

        mockMvc.perform(get("/api/sleeping-cells").param("vendor", "ALPHA"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].cellId").value("S1-1"));

        mockMvc.perform(get("/api/sleeping-cells/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.totalSuspects").value(1))
                .andExpect(jsonPath("$.data.vendorBreakdown.ALPHA").value(1));
    }

    @Test
    void twoZeroTrafficReadingsSeparatedByMissingIntervalBreakStreak() throws Exception {
        insertCell("GAP-1", "GAP", "CL-01", "ALPHA", "active");
        // Day 1: 09:55 anchor + 10:00..10:55 (12 measurable 150MB intervals)
        seedDaySeries("GAP-1", "2026-12-07T09:55:00Z", 13, 150_000_000L, 300, true);
        // Day 2: 10:00..10:15 (4 zero intervals), 10:20 MISSING, 10:25..10:55 (7 zero intervals)
        // Must produce 2 separate streaks (4 and 7), maxConsecutiveZeroIntervals=7, missingDay2Intervals=1
        seedDaySeries("GAP-1", "2026-12-08T10:00:00Z", 4, 0L, 300, false);
        seedDaySeries("GAP-1", "2026-12-08T10:25:00Z", 7, 0L, 300, false);

        mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.suspectCount").value(1))
                .andExpect(jsonPath("$.data.suspects[0].busyZeroIntervals").value(11))
                .andExpect(jsonPath("$.data.suspects[0].maxConsecutiveZeroIntervals").value(7))
                .andExpect(jsonPath("$.data.suspects[0].missingDay2Intervals").value(1))
                .andExpect(jsonPath("$.data.suspects[0].streaks.length()").value(2))
                .andExpect(jsonPath("$.data.suspects[0].streaks[0].startTimestamp").value("2026-12-08T10:00:00Z"))
                .andExpect(jsonPath("$.data.suspects[0].streaks[0].endTimestamp").value("2026-12-08T10:20:00Z"))
                .andExpect(jsonPath("$.data.suspects[0].streaks[0].intervalCount").value(4))
                .andExpect(jsonPath("$.data.suspects[0].streaks[1].startTimestamp").value("2026-12-08T10:25:00Z"))
                .andExpect(jsonPath("$.data.suspects[0].streaks[1].endTimestamp").value("2026-12-08T11:00:00Z"))
                .andExpect(jsonPath("$.data.suspects[0].streaks[1].intervalCount").value(7));
    }

    @Test
    void twoZeroTrafficReadingsSeparatedByUnavailableIntervalBreakStreak() throws Exception {
        insertCell("UNAV-1", "UNAV", "CL-02", "BRAVO", "active");
        seedDaySeries("UNAV-1", "2026-12-07T09:55:00Z", 13, 150_000_000L, 300, true);
        // Day 2: 4 available zero slots, then 1 unavailable slot (avail_sec=0), then 7 available zero slots
        seedDaySeries("UNAV-1", "2026-12-08T10:00:00Z", 4, 0L, 300, false);
        seedDaySeries("UNAV-1", "2026-12-08T10:20:00Z", 1, 0L, 0, false);
        seedDaySeries("UNAV-1", "2026-12-08T10:25:00Z", 7, 0L, 300, false);

        mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suspectCount").value(1))
                .andExpect(jsonPath("$.data.suspects[0].busyZeroIntervals").value(11))
                .andExpect(jsonPath("$.data.suspects[0].maxConsecutiveZeroIntervals").value(7))
                .andExpect(jsonPath("$.data.suspects[0].missingDay2Intervals").value(0))
                .andExpect(jsonPath("$.data.suspects[0].streaks.length()").value(2))
                .andExpect(jsonPath("$.data.suspects[0].streaks[0].intervalCount").value(4))
                .andExpect(jsonPath("$.data.suspects[0].streaks[1].intervalCount").value(7));
    }

    @Test
    void zeroTrafficStreakInterruptedByPositiveTrafficBreaksStreak() throws Exception {
        insertCell("POS-1", "POS", "CL-03", "CHARLIE", "active");
        seedDaySeries("POS-1", "2026-12-07T09:55:00Z", 13, 150_000_000L, 300, true);
        // Day 2: 5 zero slots, 1 positive slot (100 MB), 6 zero slots
        seedDaySeries("POS-1", "2026-12-08T10:00:00Z", 5, 0L, 300, false);
        seedDaySeries("POS-1", "2026-12-08T10:25:00Z", 1, 100_000_000L, 300, false);
        seedDaySeries("POS-1", "2026-12-08T10:30:00Z", 6, 0L, 300, false);

        mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suspectCount").value(1))
                .andExpect(jsonPath("$.data.suspects[0].busyZeroIntervals").value(11))
                .andExpect(jsonPath("$.data.suspects[0].maxConsecutiveZeroIntervals").value(6))
                .andExpect(jsonPath("$.data.suspects[0].streaks.length()").value(2))
                .andExpect(jsonPath("$.data.suspects[0].streaks[0].startTimestamp").value("2026-12-08T10:00:00Z"))
                .andExpect(jsonPath("$.data.suspects[0].streaks[0].endTimestamp").value("2026-12-08T10:25:00Z"))
                .andExpect(jsonPath("$.data.suspects[0].streaks[0].intervalCount").value(5))
                .andExpect(jsonPath("$.data.suspects[0].streaks[1].startTimestamp").value("2026-12-08T10:30:00Z"))
                .andExpect(jsonPath("$.data.suspects[0].streaks[1].endTimestamp").value("2026-12-08T11:00:00Z"))
                .andExpect(jsonPath("$.data.suspects[0].streaks[1].intervalCount").value(6));
    }

    @Test
    void validUninterruptedZeroTrafficStreakProducesSingleStreak() throws Exception {
        insertCell("CONT-1", "CONT", "CL-01", "ALPHA", "active");
        seedDaySeries("CONT-1", "2026-12-07T10:00:00Z", 12, 200_000_000L, 300, true);
        seedDaySeries("CONT-1", "2026-12-08T10:00:00Z", 2, 200_000_000L, 300, false);
        seedDaySeries("CONT-1", "2026-12-08T10:10:00Z", 10, 0L, 300, false);

        mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suspectCount").value(1))
                .andExpect(jsonPath("$.data.suspects[0].busyZeroIntervals").value(10))
                .andExpect(jsonPath("$.data.suspects[0].maxConsecutiveZeroIntervals").value(10))
                .andExpect(jsonPath("$.data.suspects[0].streaks.length()").value(1))
                .andExpect(jsonPath("$.data.suspects[0].streaks[0].startTimestamp").value("2026-12-08T10:10:00Z"))
                .andExpect(jsonPath("$.data.suspects[0].streaks[0].endTimestamp").value("2026-12-08T11:00:00Z"))
                .andExpect(jsonPath("$.data.suspects[0].streaks[0].intervalCount").value(10))
                .andExpect(jsonPath("$.data.suspects[0].streaks[0].durationMinutes").value(50));
    }

    @Test
    void counterRestartAndDeduplicationProduceConsistentDay1AndDay2Totals() throws Exception {
        ingestionRepository.insertCells(List.of(
                new CellRecord("RST-1", "RST", "CL-01", "ALPHA", 1800, "active", null)
        ));

        // Stage unsorted readings with duplicate (ingest_seq=10 vs ingest_seq=20) and counter restarts:
        // Day 1: 10:00 -> 100MB (first reading => delta 0)
        //        10:05 -> 300MB (dup seq 10=999MB ignored, seq 20=300MB kept => delta 200MB)
        //        10:10 -> 150MB (counter restart! 150MB < 300MB => delta 150MB)
        //        10:15..10:55 (9 more intervals incrementing +200MB each => 9 * 200MB = 1800MB)
        //        Day 1 total = 0 + 200 + 150 + 1800 = 2150 MB = 2.15 GB
        // Day 2: 10:00 -> 2150MB (continued from 1950MB => +200MB)
        //        10:05 -> 100MB (counter restart on Day 2! 100MB < 2150MB => delta 100MB)
        //        10:10..10:55 (10 intervals staying at 100MB => delta 0 each, sleeping!)
        //        Day 2 total = 200 + 100 = 300 MB = 0.30 GB
        List<KpiStagingRow> staged = new ArrayList<>();
        staged.add(stagingRow(10, "2026-12-07T10:05:00Z", "RST-1", 999_000_000L)); // lower seq duplicate
        staged.add(stagingRow(20, "2026-12-07T10:05:00Z", "RST-1", 300_000_000L)); // higher seq wins
        staged.add(stagingRow(1, "2026-12-07T10:00:00Z", "RST-1", 100_000_000L));
        staged.add(stagingRow(3, "2026-12-07T10:10:00Z", "RST-1", 150_000_000L));  // restart
        long counter = 150_000_000L;
        for (int i = 3; i < 12; i++) {
            counter += 200_000_000L;
            staged.add(stagingRow(i + 10L, Instant.parse("2026-12-07T10:00:00Z").plusSeconds(i * 300L).toString(), "RST-1", counter));
        }

        staged.add(stagingRow(30, "2026-12-08T10:00:00Z", "RST-1", counter + 200_000_000L));
        staged.add(stagingRow(31, "2026-12-08T10:05:00Z", "RST-1", 100_000_000L)); // Day 2 restart
        for (int i = 2; i < 12; i++) {
            staged.add(stagingRow(30L + i, Instant.parse("2026-12-08T10:00:00Z").plusSeconds(i * 300L).toString(), "RST-1", 100_000_000L));
        }

        ingestionRepository.insertKpiStagingBatch(staged);
        ingestionRepository.createKpiStagingIndex();
        ingestionRepository.inspectAndRegisterVendorPrbScales();
        ingestionRepository.populateCleanReadings();

        MvcResult result = mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.suspectCount").value(1))
                .andReturn();

        JsonNode suspect = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("suspects").get(0);
        assertThat(suspect.path("day1TrafficGb").asDouble()).isCloseTo(2.15, within(0.001));
        assertThat(suspect.path("day2TrafficGb").asDouble()).isCloseTo(0.30, within(0.001));
        assertThat(suspect.path("busyZeroIntervals").asInt()).isEqualTo(10);
        assertThat(suspect.path("maxConsecutiveZeroIntervals").asInt()).isEqualTo(10);
    }

    @Test
    void missingDay1BaselineSlotIsNotCountedAsNormallyBusyAndBreaksStreak() throws Exception {
        insertCell("D1MISS-1", "D1MISS", "CL-01", "ALPHA", "active");
        // Day 1: 10:00..10:20 (5 intervals), 10:25 MISSING on Day 1, 10:30..10:55 (6 intervals)
        seedDaySeries("D1MISS-1", "2026-12-07T10:00:00Z", 5, 150_000_000L, 300, true);
        seedDaySeries("D1MISS-1", "2026-12-07T10:30:00Z", 6, 150_000_000L, 300, false);

        // Day 2: all 12 intervals (10:00..10:55) have 0 bytes and avail_sec=300
        // 10:00..10:20 => 4 busy zero intervals (10:00 was anchor on D1 so no D1 slot traffic? Wait: anchor 10:00 had delta=0 on D1!)
        // Wait: 10:05..10:20 => 4 busy zero slots, 10:25 => missing on D1 (excluded!), 10:30..10:55 => 6 busy zero slots
        // Total busyZeroIntervals = 4 + 6 = 10 (NOT 11), maxConsecutiveZeroIntervals = 6!
        seedDaySeries("D1MISS-1", "2026-12-08T10:00:00Z", 12, 0L, 300, false);

        mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suspectCount").value(1))
                .andExpect(jsonPath("$.data.suspects[0].busyZeroIntervals").value(10))
                .andExpect(jsonPath("$.data.suspects[0].totalAvailableZeroIntervals").value(12))
                .andExpect(jsonPath("$.data.suspects[0].maxConsecutiveZeroIntervals").value(6))
                .andExpect(jsonPath("$.data.suspects[0].streaks.length()").value(2))
                .andExpect(jsonPath("$.data.suspects[0].streaks[0].intervalCount").value(4))
                .andExpect(jsonPath("$.data.suspects[0].streaks[1].intervalCount").value(6));
    }

    @Test
    void fullDatasetDetectsFiveExpectedSleepingCellSuspects() throws Exception {
        mockMvc.perform(post("/api/pipeline/run").param("workers", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cleanReadings").value(272912));

        MvcResult detectResult = mockMvc.perform(post("/api/sleeping-cells/detect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andReturn();

        JsonNode data = objectMapper.readTree(detectResult.getResponse().getContentAsString()).path("data");
        assertThat(data.path("suspectCount").asLong()).isEqualTo(5L);
        assertThat(data.path("highConfidenceCount").asLong()).isEqualTo(5L);

        Map<String, JsonNode> byCell = new HashMap<>();
        for (JsonNode s : data.path("suspects")) {
            byCell.put(s.path("cellId").asText(), s);
        }

        assertThat(byCell.keySet()).containsExactlyInAnyOrder(
                "MH3079-2", "MH3007-1", "MH5447-3", "MH7958-2", "MH9411-3"
        );

        assertSuspectMetrics(byCell.get("MH3079-2"), 61.56, 45.44, 57, 50, 5, 2);
        assertSuspectMetrics(byCell.get("MH3007-1"), 46.86, 36.82, 48, 48, 0, 1);
        assertSuspectMetrics(byCell.get("MH5447-3"), 156.98, 116.13, 52, 52, 1, 1);
        assertSuspectMetrics(byCell.get("MH7958-2"), 158.77, 116.58, 51, 23, 4, 3);
        assertSuspectMetrics(byCell.get("MH9411-3"), 58.29, 46.21, 44, 44, 1, 1);

        mockMvc.perform(get("/api/sleeping-cells/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.totalSuspects").value(5))
                .andExpect(jsonPath("$.data.highConfidenceCount").value(5))
                .andExpect(jsonPath("$.data.totalBusyZeroIntervals").value(252));

        mockMvc.perform(get("/api/sleeping-cells").param("site", "MH3079"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].cellId").value("MH3079-2"))
                .andExpect(jsonPath("$.data[0].streaks.length()").value(2))
                .andExpect(jsonPath("$.data[0].missingDay2Intervals").value(5));
    }

    private void assertSuspectMetrics(
            JsonNode node,
            double expectedD1Gb,
            double expectedD2Gb,
            int expectedBusyZero,
            int expectedMaxStreak,
            int expectedMissingDay2,
            int expectedStreakCount
    ) {
        assertThat(node.path("day1TrafficGb").asDouble()).isCloseTo(expectedD1Gb, within(0.01));
        assertThat(node.path("day2TrafficGb").asDouble()).isCloseTo(expectedD2Gb, within(0.01));
        assertThat(node.path("busyZeroIntervals").asInt()).isEqualTo(expectedBusyZero);
        assertThat(node.path("maxConsecutiveZeroIntervals").asInt()).isEqualTo(expectedMaxStreak);
        assertThat(node.path("missingDay2Intervals").asInt()).isEqualTo(expectedMissingDay2);
        assertThat(node.path("streaks").size()).isEqualTo(expectedStreakCount);
        assertThat(node.path("confidenceRules").asText()).isNotBlank();
    }

    private static KpiStagingRow stagingRow(long seq, String tsIsoUtc, String cellId, long dlBytesTotal) {
        return new KpiStagingRow(
                seq,
                OffsetDateTime.parse(tsIsoUtc),
                cellId,
                dlBytesTotal,
                20.0,
                5,
                0,
                10,
                300
        );
    }

    private void insertCell(String cellId, String siteId, String cluster, String vendor, String status) {
        jdbcTemplate.update("""
                INSERT INTO cells (cell_id, site_id, cluster, vendor, band_mhz, status, decommissioned_at)
                VALUES (?, ?, ?, ?, 1800, ?, NULL)
                """, cellId, siteId, cluster, vendor, status);
    }

    private void seedDaySeries(
            String cellId,
            String startIsoUtc,
            int count,
            long deltaBytes,
            int availSec,
            boolean firstIsAnchor
    ) {
        Instant start = Instant.parse(startIsoUtc);
        for (int i = 0; i < count; i++) {
            Instant ts = start.plusSeconds(i * 300L);
            long actualDelta = (firstIsAnchor && i == 0) ? 0L : deltaBytes;
            jdbcTemplate.update("""
                    INSERT INTO kpi_clean (
                        cell_id, ts, ingest_seq, dl_bytes_total, dl_bytes_delta,
                        prb_util_raw, prb_util_pct, rrc_conn, drop_calls, call_attempts, avail_sec
                    ) VALUES (?, ?, ?, ?, ?, 20.0, 20.0, ?, 0, ?, ?)
                    """,
                    cellId,
                    OffsetDateTime.ofInstant(ts, ZoneOffset.UTC),
                    seqCounter++,
                    1_000_000_000L + seqCounter * 1_000_000L,
                    actualDelta,
                    actualDelta > 0 ? 5 : 0,
                    actualDelta > 0 ? 10 : 0,
                    availSec
            );
        }
    }
}
