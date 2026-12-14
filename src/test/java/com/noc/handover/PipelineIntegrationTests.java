package com.noc.handover;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class PipelineIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void invalidWorkersReturnsBadRequestWithHandoverRef() throws Exception {
        mockMvc.perform(post("/api/pipeline/run").param("workers", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.status").value("ERROR"))
                .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"));
    }

    @Test
    void pipelineIngestsDeduplicatesAndComputesExactAnalytics() throws Exception {
        // Run with 1 worker
        mockMvc.perform(post("/api/pipeline/run").param("workers", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.state").value("COMPLETED"))
                .andExpect(jsonPath("$.data.workers").value(1))
                .andExpect(jsonPath("$.data.rawRows").value(278449))
                .andExpect(jsonPath("$.data.cleanReadings").value(272912));

        // Idempotent re-run with 4 workers
        mockMvc.perform(post("/api/pipeline/run").param("workers", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.state").value("COMPLETED"))
                .andExpect(jsonPath("$.data.workers").value(4))
                .andExpect(jsonPath("$.data.rawRows").value(278449))
                .andExpect(jsonPath("$.data.cleanReadings").value(272912));

        // Status endpoint check
        mockMvc.perform(get("/api/pipeline/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andExpect(jsonPath("$.data.state").value("COMPLETED"))
                .andExpect(jsonPath("$.data.workers").value(4))
                .andExpect(jsonPath("$.data.cleanReadings").value(272912));

        // Blank prb_util values must be stored as SQL NULL (not 0.0)
        Long nullPrbCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kpi_clean WHERE prb_util_pct IS NULL", Long.class);
        assertThat(nullPrbCount).isEqualTo(1418L);

        // Analytics summary endpoint check
        MvcResult summaryResult = mockMvc.perform(get("/api/analytics/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handover_ref").value("NOC-3725"))
                .andReturn();

        JsonNode root = objectMapper.readTree(summaryResult.getResponse().getContentAsString());
        JsonNode data = root.path("data");

        assertThat(data.path("cleanReadings").asLong()).isEqualTo(272912L);
        assertThat(data.path("totalTrafficGb").asDouble()).isCloseTo(64638.78, within(0.01));
        assertThat(data.path("meanPrbPercent").asDouble()).isCloseTo(42.09, within(0.01));

        JsonNode vendorStats = data.path("vendorPrbStats");
        assertThat(vendorStats.size()).isEqualTo(3);
        for (JsonNode vendorNode : vendorStats) {
            String vendor = vendorNode.path("vendor").asText();
            String scale = vendorNode.path("scale").asText();
            if ("CHARLIE".equals(vendor)) {
                assertThat(scale).isEqualTo("0..1");
            } else {
                assertThat(scale).isEqualTo("0..100");
            }
        }
    }
}
